package dev.growth.config.interfaces;

import dev.growth.config.application.ConfigService;
import dev.growth.config.application.LongPollingService;
import dev.growth.config.common.ApiResult;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/configs")
public class ConfigController {
    private final ConfigService configService;
    private final LongPollingService longPollingService;

    public ConfigController(ConfigService configService, LongPollingService longPollingService) {
        this.configService = configService;
        this.longPollingService = longPollingService;
    }

    public record SaveDraftRequest(String tenant, String env, String appName, String namespace,
                                   String key, String value, String valueType, String operator) { }

    public record PublishRequest(String tenant, String env, String appName, String namespace, String operator) { }

    public record RollbackRequest(String tenant, String env, String appName, String namespace,
                                  long targetVersion, String operator) { }

    public record ListenRequest(String tenant, String env, String appName, String namespace,
                                long appId, Map<String, String> md5, Long waitMs) { }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    @PostMapping
    public ApiResult<Map<String, Object>> save(@RequestBody SaveDraftRequest request) {
        String md5 = configService.saveDraft(orDefault(request.tenant(), "default"), orDefault(request.env(), "prod"),
                request.appName(), orDefault(request.namespace(), "public"), request.key(), request.value(),
                request.valueType(), request.operator());
        return ApiResult.ok(Map.of("md5", md5));
    }

    @PostMapping("/publish")
    public ApiResult<Map<String, Object>> publish(@RequestBody PublishRequest request) {
        return ApiResult.ok(configService.publish(orDefault(request.tenant(), "default"),
                orDefault(request.env(), "prod"), request.appName(), orDefault(request.namespace(), "public"),
                request.operator()));
    }

    @GetMapping("/versions")
    public ApiResult<List<Map<String, Object>>> versions(@RequestParam String appName,
                                                         @RequestParam(defaultValue = "default") String tenant,
                                                         @RequestParam(defaultValue = "prod") String env,
                                                         @RequestParam(defaultValue = "public") String namespace) {
        return ApiResult.ok(configService.versions(tenant, env, appName, namespace));
    }

    @GetMapping("/diff")
    public ApiResult<Map<String, Object>> diff(@RequestParam String appName, @RequestParam long from,
                                               @RequestParam long to,
                                               @RequestParam(defaultValue = "default") String tenant,
                                               @RequestParam(defaultValue = "prod") String env,
                                               @RequestParam(defaultValue = "public") String namespace) {
        return ApiResult.ok(configService.diff(tenant, env, appName, namespace, from, to));
    }

    @PostMapping("/rollback")
    public ApiResult<Map<String, Object>> rollback(@RequestBody RollbackRequest request) {
        return ApiResult.ok(configService.rollback(orDefault(request.tenant(), "default"),
                orDefault(request.env(), "prod"), request.appName(), orDefault(request.namespace(), "public"),
                request.targetVersion(), request.operator()));
    }

    @PostMapping("/listener")
    public ApiResult<Map<String, Object>> listener(@RequestBody ListenRequest request) {
        long appId;
        if (request.appId() > 0) {
            appId = request.appId();
        } else {
            appId = configService.appId(orDefault(request.tenant(), "default"), orDefault(request.env(), "prod"),
                    request.appName(), orDefault(request.namespace(), "public"));
        }
        long waitMs = request.waitMs() == null ? 0 : request.waitMs();
        return ApiResult.ok(longPollingService.listen(appId, request.md5(), waitMs));
    }

    @GetMapping("/pull")
    public ApiResult<Map<String, Object>> pull(@RequestParam String appName,
                                               @RequestParam(defaultValue = "default") String tenant,
                                               @RequestParam(defaultValue = "prod") String env,
                                               @RequestParam(defaultValue = "public") String namespace) {
        return ApiResult.ok(configService.pull(tenant, env, appName, namespace));
    }
}