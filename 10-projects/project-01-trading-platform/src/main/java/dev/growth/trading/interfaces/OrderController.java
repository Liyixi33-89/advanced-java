package dev.growth.trading.interfaces;

import dev.growth.trading.application.OrderService;
import dev.growth.trading.common.ApiResult;
import dev.growth.trading.common.BizException;
import dev.growth.trading.common.MetricsRegistry;
import dev.growth.trading.common.OrderGuard;
import dev.growth.trading.domain.OrderRepository;
import dev.growth.trading.domain.SkuRepository;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class OrderController {
    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final SkuRepository skuRepository;
    private final OrderGuard orderGuard;
    private final MetricsRegistry metrics;

    public OrderController(OrderService orderService, OrderRepository orderRepository, SkuRepository skuRepository,
                           OrderGuard orderGuard, MetricsRegistry metrics) {
        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.skuRepository = skuRepository;
        this.orderGuard = orderGuard;
        this.metrics = metrics;
    }

    public record CreateOrderRequest(long userId, long skuId, int quantity, String requestId) { }

    public record CancelResult(boolean cancelled) { }

    @GetMapping("/products")
    public ApiResult<List<Map<String, Object>>> products(@RequestParam(defaultValue = "0") long cursor,
                                                         @RequestParam(defaultValue = "20") int size) {
        return ApiResult.ok(skuRepository.list(cursor, Math.min(Math.max(size, 1), 100)));
    }

    @PostMapping("/orders")
    public ApiResult<Map<String, Object>> create(@RequestBody CreateOrderRequest request) {
        String rejected = orderGuard.check();
        if (rejected != null) {
            if ("RATE_LIMITED".equals(rejected)) {
                throw new BizException("4291", "请求过于频繁，请稍后再试");
            }
            throw new BizException("5031", "下单服务繁忙，请稍后再试");
        }
        try {
            Map<String, Object> result = orderService.createOrder(request.userId(), request.skuId(),
                    request.quantity(), request.requestId());
            orderGuard.onSuccess();
            return ApiResult.ok(result);
        } catch (BizException businessError) {
            // 业务拒绝（库存不足/重复请求等）不是系统故障，不计入熔断失败
            throw businessError;
        } catch (RuntimeException systemError) {
            orderGuard.onFailure();
            throw systemError;
        }
    }

    /** T-P3 可观测性：内存指标快照（不引入 Micrometer，最小可验证实现）。 */
    @GetMapping("/metrics")
    public ApiResult<Map<String, Object>> metrics() {
        Map<String, Object> snapshot = new LinkedHashMap<>(metrics.snapshot());
        snapshot.put("circuitBreaker", orderGuard.state().name());
        return ApiResult.ok(snapshot);
    }

    @GetMapping("/health")
    public ApiResult<Map<String, Object>> health() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "UP");
        out.put("circuitBreaker", orderGuard.state().name());
        return ApiResult.ok(out);
    }

    @GetMapping("/orders/{orderNo}")
    public ApiResult<Map<String, Object>> detail(@PathVariable String orderNo) {
        return ApiResult.ok(orderService.findOrder(orderNo));
    }

    @GetMapping("/orders")
    public ApiResult<List<Map<String, Object>>> page(@RequestParam long userId,
                                                     @RequestParam(required = false) Long cursor,
                                                     @RequestParam(defaultValue = "20") int size) {
        return ApiResult.ok(orderService.page(userId, cursor, size));
    }

    @PostMapping("/orders/{orderNo}/cancel")
    public ApiResult<CancelResult> cancel(@PathVariable String orderNo) {
        return ApiResult.ok(new CancelResult(orderService.cancel(orderNo)));
    }
}