package dev.growth.trading.application;

import dev.growth.trading.common.BizException;
import dev.growth.trading.domain.IdempotentRepository;
import dev.growth.trading.domain.OrderRepository;
import dev.growth.trading.domain.OrderStatus;
import dev.growth.trading.domain.OutboxRepository;
import dev.growth.trading.domain.PaymentRepository;
import dev.growth.trading.domain.StockRepository;
import dev.growth.trading.domain.StockReserveRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

@Service
public class PaymentService {
    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final StockRepository stockRepository;
    private final StockReserveRepository reserveRepository;
    private final OutboxRepository outboxRepository;
    private final IdempotentRepository idempotency;

    public PaymentService(PaymentRepository paymentRepository, OrderRepository orderRepository,
                          StockRepository stockRepository, StockReserveRepository reserveRepository,
                          OutboxRepository outboxRepository, IdempotentRepository idempotency) {
        this.paymentRepository = paymentRepository;
        this.orderRepository = orderRepository;
        this.stockRepository = stockRepository;
        this.reserveRepository = reserveRepository;
        this.outboxRepository = outboxRepository;
        this.idempotency = idempotency;
    }

    /** 发起 Mock 支付，返回 payNo。 */
    @Transactional
    public Map<String, Object> createPayment(String orderNo) {
        Map<String, Object> order = orderRepository.findByOrderNo(orderNo);
        if (order == null) {
            throw new BizException("2003", "订单不存在");
        }
        int status = ((Number) order.get("status")).intValue();
        if (status != OrderStatus.CREATED.code()) {
            throw new BizException("2002", "订单状态不允许支付");
        }
        String payNo = "PAY" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        paymentRepository.insert(payNo, orderNo, "MOCK", (BigDecimal) order.get("pay_amount"));
        return Map.of("payNo", payNo, "orderNo", orderNo, "amount", order.get("pay_amount"));
    }

    /**
     * 支付回调：验证金额、幂等（重复回调返回成功）、状态机只允许 CREATED→PAID；
     * 成功后同事务确认库存预占并写 OrderPaid Outbox 事件。
     */
    @Transactional
    public String handleCallback(String payNo, String channelTradeNo, BigDecimal amount, String rawPayload) {
        Map<String, Object> payment = paymentRepository.findByPayNo(payNo);
        if (payment == null) {
            paymentRepository.insertCallbackLog(payNo, rawPayload, 3);
            throw new BizException("2003", "支付单不存在");
        }
        if (((Number) payment.get("status")).intValue() == 2) {
            paymentRepository.insertCallbackLog(payNo, rawPayload, 2);
            return "DUPLICATE_OK";
        }
        BigDecimal expected = (BigDecimal) payment.get("amount");
        if (expected.compareTo(amount) != 0) {
            paymentRepository.insertCallbackLog(payNo, rawPayload, 3);
            throw new BizException("2001", "回调金额不一致");
        }
        String orderNo = String.valueOf(payment.get("order_no"));
        Map<String, Object> order = orderRepository.findByOrderNo(orderNo);
        if (order == null) {
            paymentRepository.insertCallbackLog(payNo, rawPayload, 3);
            throw new BizException("2003", "订单不存在");
        }
        OrderStatus current = OrderStatus.fromCode(((Number) order.get("status")).intValue());
        if (current == OrderStatus.PAID) {
            paymentRepository.insertCallbackLog(payNo, rawPayload, 2);
            return "DUPLICATE_OK";
        }
        current.assertCanTransferTo(OrderStatus.PAID);
        if (paymentRepository.markSuccess(payNo, channelTradeNo) != 1) {
            paymentRepository.insertCallbackLog(payNo, rawPayload, 2);
            return "DUPLICATE_OK";
        }
        if (orderRepository.markPaid(orderNo) != 1) {
            throw new BizException("2002", "订单状态变更失败");
        }
        for (Map<String, Object> reserve : reserveRepository.findByOrder(orderNo)) {
            if (((Number) reserve.get("status")).intValue() == 1) {
                stockRepository.confirm(((Number) reserve.get("sku_id")).longValue(),
                        ((Number) reserve.get("quantity")).intValue());
                reserveRepository.markConfirmed(String.valueOf(reserve.get("reserve_no")));
            }
        }
        outboxRepository.insert("ORDER", orderNo, "OrderPaid", "{\"orderNo\":\"" + orderNo + "\"}");
        paymentRepository.insertCallbackLog(payNo, rawPayload, 1);
        return "OK";
    }
}