package dev.growth.trading.interfaces;

import dev.growth.trading.application.OrderService;
import dev.growth.trading.common.ApiResult;
import dev.growth.trading.domain.OrderRepository;
import dev.growth.trading.domain.SkuRepository;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class OrderController {
    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final SkuRepository skuRepository;

    public OrderController(OrderService orderService, OrderRepository orderRepository, SkuRepository skuRepository) {
        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.skuRepository = skuRepository;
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
        return ApiResult.ok(orderService.createOrder(request.userId(), request.skuId(),
                request.quantity(), request.requestId()));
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