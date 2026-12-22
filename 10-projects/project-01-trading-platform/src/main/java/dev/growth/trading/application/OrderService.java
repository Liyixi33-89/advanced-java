package dev.growth.trading.application;

import dev.growth.trading.common.BizException;
import dev.growth.trading.domain.IdempotentRepository;
import dev.growth.trading.domain.OrderRepository;
import dev.growth.trading.domain.OrderStatus;
import dev.growth.trading.domain.OutboxRepository;
import dev.growth.trading.domain.SkuRepository;
import dev.growth.trading.domain.StockRepository;
import dev.growth.trading.domain.StockReserveRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class OrderService {
    private static final DateTimeFormatter ORDER_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private final OrderRepository orderRepository;
    private final IdempotentRepository idempotency;
    private final SkuRepository skuRepository;
    private final StockRepository stockRepository;
    private final StockReserveRepository reserveRepository;
    private final OutboxRepository outboxRepository;

    public OrderService(OrderRepository orderRepository, IdempotentRepository idempotency,
                        SkuRepository skuRepository, StockRepository stockRepository,
                        StockReserveRepository reserveRepository, OutboxRepository outboxRepository) {
        this.orderRepository = orderRepository;
        this.idempotency = idempotency;
        this.skuRepository = skuRepository;
        this.stockRepository = stockRepository;
        this.reserveRepository = reserveRepository;
        this.outboxRepository = outboxRepository;
    }

    /** 下单：幂等检查 → 商品校验 → 条件更新预占 → 订单+Outbox 同事务。 */
    @Transactional
    public Map<String, Object> createOrder(long userId, long skuId, int quantity, String requestId) {
        if (quantity <= 0) {
            throw new BizException("1001", "quantity must be positive");
        }
        if (requestId == null || requestId.isBlank()) {
            throw new BizException("1001", "requestId required");
        }
        Map<String, Object> existing = idempotency.findSuccess("ORDER_CREATE", requestId);
        if (existing != null) {
            Map<String, Object> order = orderRepository.findByOrderNo(String.valueOf(existing.get("orderNo")));
            if (order != null) {
                return Map.of("orderNo", order.get("order_no"),
                        "payAmount", String.valueOf(order.get("pay_amount")),
                        "payDeadline", String.valueOf(order.get("pay_deadline")));
            }
        }
        if (!idempotency.tryStart("ORDER_CREATE", requestId)) {
            throw new BizException("3001", "重复请求");
        }
        Map<String, Object> sku = skuRepository.findById(skuId);
        if (sku == null || ((Number) sku.get("status")).intValue() != 1) {
            idempotency.markFailed("ORDER_CREATE", requestId);
            throw new BizException("2001", "商品不存在或已下架");
        }
        BigDecimal price = (BigDecimal) sku.get("price");
        BigDecimal amount = price.multiply(BigDecimal.valueOf(quantity));
        String orderNo = nextOrderNo();
        LocalDateTime deadline = LocalDateTime.now().plusMinutes(30);
        if (!stockRepository.tryLock(skuId, quantity)) {
            idempotency.markFailed("ORDER_CREATE", requestId);
            throw new BizException("2001", "库存不足");
        }
        orderRepository.insert(orderNo, userId, amount, deadline);
        orderRepository.insertItem(orderNo, skuId, String.valueOf(sku.get("sku_name")),
                String.valueOf(sku.get("spec_json")), price, quantity);
        reserveRepository.insert(orderNo, orderNo, skuId, quantity, deadline);
        outboxRepository.insert("ORDER", orderNo, "OrderCreated",
                "{\"orderNo\":\"" + orderNo + "\",\"skuId\":" + skuId + ",\"quantity\":" + quantity + "}");
        Map<String, Object> result = Map.of("orderNo", orderNo, "payAmount", amount.toPlainString(),
                "payDeadline", deadline.toString());
        idempotency.markSuccess("ORDER_CREATE", requestId, result.get("orderNo").toString());
        return result;
    }

    public Map<String, Object> findOrder(String orderNo) {
        Map<String, Object> order = orderRepository.findByOrderNo(orderNo);
        if (order == null) {
            throw new BizException("2003", "订单不存在");
        }
        return order;
    }

    public List<Map<String, Object>> page(long userId, Long cursor, int size) {
        int pageSize = Math.min(Math.max(size, 1), 100);
        List<Map<String, Object>> rows = orderRepository.pageByUser(userId, cursor, pageSize);
        return rows.size() > pageSize ? rows.subList(0, pageSize) : rows;
    }

    /** 取消：只允许 CREATED → CANCELLED，释放预占库存。 */
    @Transactional
    public boolean cancel(String orderNo) {
        Map<String, Object> order = orderRepository.findByOrderNo(orderNo);
        if (order == null) {
            throw new BizException("2003", "订单不存在");
        }
        int current = ((Number) order.get("status")).intValue();
        OrderStatus status = OrderStatus.fromCode(current);
        if (status == OrderStatus.CANCELLED) {
            return false;
        }
        status.assertCanTransferTo(OrderStatus.CANCELLED);
        if (orderRepository.markCancelled(orderNo) != 1) {
            return false;
        }
        for (Map<String, Object> reserve : reserveRepository.findByOrder(orderNo)) {
            if (((Number) reserve.get("status")).intValue() == 1) {
                stockRepository.release(((Number) reserve.get("sku_id")).longValue(),
                        ((Number) reserve.get("quantity")).intValue());
                reserveRepository.markReleased(String.valueOf(reserve.get("reserve_no")));
            }
        }
        return true;
    }

    private String nextOrderNo() {
        return LocalDateTime.now().format(ORDER_TS) + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}