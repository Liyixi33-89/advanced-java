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
    private final dev.growth.trading.common.DegradeSwitch degradeSwitch;
    private final dev.growth.trading.common.ConfigCenterDegradeClient configCenterDegradeClient;

    public OrderController(OrderService orderService, OrderRepository orderRepository, SkuRepository skuRepository,
                           OrderGuard orderGuard, MetricsRegistry metrics,
                           dev.growth.trading.common.DegradeSwitch degradeSwitch,
                           dev.growth.trading.common.ConfigCenterDegradeClient configCenterDegradeClient) {
        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.skuRepository = skuRepository;
        this.orderGuard = orderGuard;
        this.metrics = metrics;
        this.degradeSwitch = degradeSwitch;
        this.configCenterDegradeClient = configCenterDegradeClient;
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

    public record DegradeRequest(String name, Boolean degraded) { }

    /** T-P3 降级开关：非核心读接口演示（商品列表降级返回空列表 + 提示）。 */
    @PostMapping("/degrade")
    public ApiResult<Map<String, Object>> setDegrade(@RequestBody DegradeRequest request) {
        boolean value = request.degraded() != null && request.degraded();
        degradeSwitch.set(request.name(), value);
        return ApiResult.ok(Map.of("name", request.name(), "degraded", value));
    }

    @GetMapping("/degrade")
    public ApiResult<Map<String, Boolean>> degradeStatus() {
        return ApiResult.ok(degradeSwitch.snapshot());
    }

    /** 从配置中心拉取降级开关（degrade.{name}）并应用到本地；返回应用数量（-1 表示拉取失败，保留旧值）。 */
    @PostMapping("/degrade/refresh")
    public ApiResult<Map<String, Object>> refreshDegrade() {
        int applied = configCenterDegradeClient.refresh();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("applied", applied);
        out.put("enabled", configCenterDegradeClient.isEnabled());
        out.put("lastError", configCenterDegradeClient.lastError());
        out.put("switches", degradeSwitch.snapshot());
        return ApiResult.ok(out);
    }

    @GetMapping("/degrade/status")
    public ApiResult<Map<String, Object>> degradeConfigStatus() {
        return ApiResult.ok(configCenterDegradeClient.status());
    }

    /** 非核心接口示例：商品列表。降级开关打开时返回空列表（不访问 DB），保留核心下单链路。 */
    @GetMapping("/products/degraded")
    public ApiResult<Map<String, Object>> productsDegraded(@RequestParam(defaultValue = "0") long cursor,
                                                          @RequestParam(defaultValue = "20") int size) {
        if (degradeSwitch.isDegraded("product.list")) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("degraded", true);
            out.put("items", List.of());
            out.put("message", "非核心功能已降级");
            return ApiResult.ok(out);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("degraded", false);
        out.put("items", skuRepository.list(cursor, Math.min(Math.max(size, 1), 100)));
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