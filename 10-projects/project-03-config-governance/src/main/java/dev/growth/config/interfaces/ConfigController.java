package dev.growth.config.interfaces;

import dev.growth.config.application.ConfigService;
import dev.growth.config.application.LongPollingService;
import dev.growth.config.common.ApiResult;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/configs")
public class ConfigController {
    private final ConfigService configService;
    private final LongPollingService longPollingService;
    private final dev.growth.config.application.GrayReleaseService grayReleaseService;

    public ConfigController(ConfigService configService, LongPollingService longPollingService,
                            dev.growth.config.application.GrayReleaseService grayReleaseService) {
        this.configService = configService;
        this.longPollingService = longPollingService;
        this.grayReleaseService = grayReleaseService;
    }

    public record GrayRequest(String tenant, String env, String appName, String namespace,
                              long version, String targetType, String targetValue, String operator) { }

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

    /**
     * 长轮询（DeferredResult 非阻塞）：请求线程立即释放，变更/超时后由容器线程写回。
     * 客户端可带 waitMs 控制挂起上限；未变更时返回空 changedKeys。
     */
    @PostMapping("/listener")
    public org.springframework.web.context.request.async.DeferredResult<ApiResult<Map<String, Object>>> listener(
            @RequestBody ListenRequest request) {
        long appId;
        if (request.appId() > 0) {
            appId = request.appId();
        } else {
            appId = configService.appId(orDefault(request.tenant(), "default"), orDefault(request.env(), "prod"),
                    request.appName(), orDefault(request.namespace(), "public"));
        }
        long waitMs = request.waitMs() == null ? 0 : request.waitMs();
        org.springframework.web.context.request.async.DeferredResult<ApiResult<Map<String, Object>>> deferred =
                new org.springframework.web.context.request.async.DeferredResult<>(
                        Math.max(waitMs, 1000) + 2000);
        longPollingService.listenAsync(appId, request.md5(), waitMs)
                .whenComplete((data, error) -> {
                    if (error != null) {
                        deferred.setErrorResult(ApiResult.fail("5000", "long poll failed"));
                    } else {
                        deferred.setResult(ApiResult.ok(data));
                    }
                });
        return deferred;
    }

    @GetMapping("/pull")
    public ApiResult<Map<String, Object>> pull(@RequestParam String appName,
                                               @RequestParam(defaultValue = "default") String tenant,
                                               @RequestParam(defaultValue = "prod") String env,
                                               @RequestParam(defaultValue = "public") String namespace,
                                               @RequestParam(required = false) String clientId,
                                               @RequestParam(required = false) String ip) {
        long appId = configService.appId(tenant, env, appName, namespace);
        Long grayVersion = clientId == null && ip == null ? null
                : grayReleaseService.resolveGrayVersion(appId, clientId, ip, null);
        if (grayVersion != null) {
            Map<String, Object> snap = grayReleaseService.snapshotOfVersion(appId, grayVersion);
            if (snap != null) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("appId", appId);
                out.put("gray", true);
                out.putAll(snap);
                return ApiResult.ok(out);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("gray", false);
        out.putAll(configService.pull(tenant, env, appName, namespace));
        return ApiResult.ok(out);
    }

    @PostMapping("/gray")
    public ApiResult<Map<String, Object>> createGray(@RequestBody GrayRequest request) {
        long appId = configService.appId(orDefault(request.tenant(), "default"), orDefault(request.env(), "prod"),
                request.appName(), orDefault(request.namespace(), "public"));
        long releaseId = grayReleaseService.createGray(appId, request.version(), request.targetType(),
                request.targetValue(), request.operator());
        return ApiResult.ok(Map.of("releaseId", releaseId));
    }

    @PostMapping("/gray/close")
    public ApiResult<Map<String, Object>> closeGray(@RequestParam String appName,
                                                    @RequestParam(defaultValue = "default") String tenant,
                                                    @RequestParam(defaultValue = "prod") String env,
                                                    @RequestParam(defaultValue = "public") String namespace) {
        long appId = configService.appId(tenant, env, appName, namespace);
        return ApiResult.ok(Map.of("closed", grayReleaseService.closeGray(appId)));
    }

    @GetMapping("/gray/releases")
    public ApiResult<List<Map<String, Object>>> releases(@RequestParam String appName,
                                                         @RequestParam(defaultValue = "default") String tenant,
                                                         @RequestParam(defaultValue = "prod") String env,
                                                         @RequestParam(defaultValue = "public") String namespace) {
        long appId = configService.appId(tenant, env, appName, namespace);
        return ApiResult.ok(grayReleaseService.listReleases(appId));
    }
}