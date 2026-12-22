package dev.growth.trading.application;

import dev.growth.trading.domain.OrderRepository;
import dev.growth.trading.domain.OrderStatus;
import dev.growth.trading.domain.StockRepository;
import dev.growth.trading.domain.StockReserveRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * T-P2：预占超时释放。扫描 status=1 且 expire_at < now 的预占记录，
 * 取消对应 CREATED 订单并释放库存；已支付订单不会被错误释放。
 */
@Service
public class StockReserveExpiryService {
    private final StockReserveRepository reserveRepository;
    private final StockRepository stockRepository;
    private final OrderRepository orderRepository;

    public StockReserveExpiryService(StockReserveRepository reserveRepository, StockRepository stockRepository,
                                     OrderRepository orderRepository) {
        this.reserveRepository = reserveRepository;
        this.stockRepository = stockRepository;
        this.orderRepository = orderRepository;
    }

    /** 返回本次释放的预占数量。 */
    @Transactional
    public int releaseExpired(LocalDateTime now) {
        List<Map<String, Object>> expired = reserveRepository.findExpired(now);
        int released = 0;
        for (Map<String, Object> reserve : expired) {
            String reserveNo = String.valueOf(reserve.get("reserve_no"));
            String orderNo = String.valueOf(reserve.get("order_no"));
            Map<String, Object> order = orderRepository.findByOrderNo(orderNo);
            if (order == null) {
                reserveRepository.markReleased(reserveNo);
                released++;
                continue;
            }
            int status = ((Number) order.get("status")).intValue();
            if (status != OrderStatus.CREATED.code()) {
                // 已支付/已取消：仅关闭预占记录（支付时已 confirm）
                reserveRepository.markReleased(reserveNo);
                continue;
            }
            if (orderRepository.markCancelled(orderNo) == 1) {
                stockRepository.release(((Number) reserve.get("sku_id")).longValue(),
                        ((Number) reserve.get("quantity")).intValue());
            }
            reserveRepository.markReleased(reserveNo);
            released++;
        }
        return released;
    }
}