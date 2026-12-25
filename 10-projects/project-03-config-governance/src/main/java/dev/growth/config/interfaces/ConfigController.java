package dev.growth.config.interfaces;

import dev.growth.config.application.ConfigService;
import dev.growth.config.application.LongPollingService;
import dev.growth.config.common.ApiResult;
import dev.growth.config.common.BizException;
import dev.growth.config.domain.ConfigRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/configs")
public class ConfigController {
    private final ConfigService configService;
    private final LongPollingService longPollingService;
    private final dev.growth.config.application.GrayReleaseService grayReleaseService;
    private final dev.growth.config.application.BatchReleaseService batchReleaseService;
    private final dev.growth.config.application.ClientInstanceService clientInstanceService;
    private final dev.growth.config.application.TenantGuard tenantGuard;
    private final ConfigRepository configRepository;
    private final dev.growth.config.common.ConfigMetrics configMetrics;

    public ConfigController(ConfigService configService, LongPollingService longPollingService,
                            dev.growth.config.application.GrayReleaseService grayReleaseService,
                            dev.growth.config.application.BatchReleaseService batchReleaseService,
                            dev.growth.config.application.ClientInstanceService clientInstanceService,
                            dev.growth.config.application.TenantGuard tenantGuard,
                            ConfigRepository configRepository,
                            dev.growth.config.common.ConfigMetrics configMetrics) {
        this.configService = configService;
        this.longPollingService = longPollingService;
        this.grayReleaseService = grayReleaseService;
        this.batchReleaseService = batchReleaseService;
        this.clientInstanceService = clientInstanceService;
        this.tenantGuard = tenantGuard;
        this.configRepository = configRepository;
        this.configMetrics = configMetrics;
    }

    public record GrayRequest(String tenant, String env, String appName, String namespace,
                              long version, String targetType, String targetValue) { }

    public record SaveDraftRequest(String tenant, String env, String appName, String namespace,
                                   String key, String value, String valueType) { }

    public record PublishRequest(String tenant, String env, String appName, String namespace) { }

    public record RollbackRequest(String tenant, String env, String appName, String namespace,
                                  long targetVersion) { }

    public record ListenRequest(String tenant, String env, String appName, String namespace,
                                long appId, Map<String, String> md5, Long waitMs, Long version) { }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    @GetMapping("/csrf")
    public ApiResult<Map<String, String>> csrf(CsrfToken token) {
        return ApiResult.ok(Map.of("headerName", token.getHeaderName(), "token", token.getToken()));
    }

    @PostMapping
    public ApiResult<Map<String, Object>> save(@RequestBody SaveDraftRequest request, Principal actor) {
        String tenant = orDefault(request.tenant(), "default");
        tenantGuard.requireWrite(tenant, actor.getName());
        String md5 = configService.saveDraft(tenant, orDefault(request.env(), "prod"),
                request.appName(), orDefault(request.namespace(), "public"), request.key(), request.value(),
                request.valueType(), actor.getName());
        return ApiResult.ok(Map.of("md5", md5));
    }

    @PostMapping("/publish")
    public ApiResult<Map<String, Object>> publish(@RequestBody PublishRequest request, Principal actor) {
        String tenant = orDefault(request.tenant(), "default");
        tenantGuard.requireWrite(tenant, actor.getName());
        return ApiResult.ok(configService.publish(tenant,
                orDefault(request.env(), "prod"), request.appName(), orDefault(request.namespace(), "public"),
                actor.getName()));
    }

    @GetMapping("/versions")
    public ApiResult<List<Map<String, Object>>> versions(@RequestParam String appName,
                                                         @RequestParam(defaultValue = "default") String tenant,
                                                         @RequestParam(defaultValue = "prod") String env,
                                                         @RequestParam(defaultValue = "public") String namespace,
                                                         Principal actor) {
        tenantGuard.requireRead(tenant, actor.getName());
        return ApiResult.ok(configService.versions(tenant, env, appName, namespace));
    }

    @GetMapping("/diff")
    public ApiResult<Map<String, Object>> diff(@RequestParam String appName, @RequestParam long from,
                                               @RequestParam long to,
                                               @RequestParam(defaultValue = "default") String tenant,
                                               @RequestParam(defaultValue = "prod") String env,
                                               @RequestParam(defaultValue = "public") String namespace,
                                               Principal actor) {
        tenantGuard.requireRead(tenant, actor.getName());
        return ApiResult.ok(configService.diff(tenant, env, appName, namespace, from, to));
    }

    @PostMapping("/rollback")
    public ApiResult<Map<String, Object>> rollback(@RequestBody RollbackRequest request, Principal actor) {
        String tenant = orDefault(request.tenant(), "default");
        tenantGuard.requireWrite(tenant, actor.getName());
        return ApiResult.ok(configService.rollback(tenant,
                orDefault(request.env(), "prod"), request.appName(), orDefault(request.namespace(), "public"),
                request.targetVersion(), actor.getName()));
    }

    /**
     * 长轮询（DeferredResult 非阻塞）：请求线程立即释放，变更/超时后由容器线程写回。
     * 客户端可带 waitMs 控制挂起上限；未变更时返回空 changedKeys。
     */
    @PostMapping("/listener")
    public org.springframework.web.context.request.async.DeferredResult<ApiResult<Map<String, Object>>> listener(
            @RequestBody ListenRequest request, Principal actor) {
        long appId;
        if (request.appId() > 0) {
            appId = request.appId();
            String tenant = configRepository.findAppTenant(appId);
            if (tenant == null) {
                throw new BizException("2001", "应用不存在");
            }
            tenantGuard.requireRead(tenant, actor.getName());
        } else {
            String tenant = orDefault(request.tenant(), "default");
            tenantGuard.requireRead(tenant, actor.getName());
            appId = configService.appId(tenant, orDefault(request.env(), "prod"),
                    request.appName(), orDefault(request.namespace(), "public"));
        }
        long waitMs = request.waitMs() == null ? 0 : request.waitMs();
        org.springframework.web.context.request.async.DeferredResult<ApiResult<Map<String, Object>>> deferred =
                new org.springframework.web.context.request.async.DeferredResult<>(
                        Math.max(waitMs, 1000) + 2000);
        longPollingService.listenAsync(appId, request.md5(), waitMs, request.version())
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
                                               @RequestParam(required = false) String ip, Principal actor) {
        tenantGuard.requireRead(tenant, actor.getName());
        long appId = configService.appId(tenant, env, appName, namespace);
        Long grayVersion = clientId == null && ip == null ? null
                : grayReleaseService.resolveGrayVersion(appId, clientId, ip, null);
        Long batchVersion = grayVersion == null && clientId != null
                ? batchReleaseService.resolveBatchVersion(appId, clientId) : null;
        if (batchVersion != null) {
            grayVersion = batchVersion;
        }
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
    public ApiResult<Map<String, Object>> createGray(@RequestBody GrayRequest request, Principal actor) {
        String tenant = orDefault(request.tenant(), "default");
        tenantGuard.requireWrite(tenant, actor.getName());
        long appId = configService.appId(tenant, orDefault(request.env(), "prod"),
                request.appName(), orDefault(request.namespace(), "public"));
        long releaseId = grayReleaseService.createGray(appId, request.version(), request.targetType(),
                request.targetValue(), actor.getName());
        return ApiResult.ok(Map.of("releaseId", releaseId));
    }

    @PostMapping("/gray/close")
    public ApiResult<Map<String, Object>> closeGray(@RequestParam String appName,
                                                    @RequestParam(defaultValue = "default") String tenant,
                                                    @RequestParam(defaultValue = "prod") String env,
                                                    @RequestParam(defaultValue = "public") String namespace,
                                                    Principal actor) {
        tenantGuard.requireWrite(tenant, actor.getName());
        long appId = configService.appId(tenant, env, appName, namespace);
        return ApiResult.ok(Map.of("closed", grayReleaseService.closeGray(appId)));
    }

    @GetMapping("/gray/releases")
    public ApiResult<List<Map<String, Object>>> releases(@RequestParam String appName,
                                                         @RequestParam(defaultValue = "default") String tenant,
                                                         @RequestParam(defaultValue = "prod") String env,
                                                         @RequestParam(defaultValue = "public") String namespace,
                                                         Principal actor) {
        tenantGuard.requireRead(tenant, actor.getName());
        long appId = configService.appId(tenant, env, appName, namespace);
        return ApiResult.ok(grayReleaseService.listReleases(appId));
    }

    public record BatchStartRequest(String tenant, String env, String appName, String namespace,
                                    long version, int batchTotal) { }

    public record BatchAbortRequest(String reason) { }

    public record ClientReportRequest(String tenant, String env, String appName, String namespace,
                                      String clientId, String ip, long currentVersion) { }

    public record MemberGrantRequest(String tenant, String operator, String role) { }

    @PostMapping("/batch")
    public ApiResult<Map<String, Object>> startBatch(@RequestBody BatchStartRequest request, Principal actor) {
        String tenant = orDefault(request.tenant(), "default");
        tenantGuard.requireWrite(tenant, actor.getName());
        long appId = configService.appId(tenant, orDefault(request.env(), "prod"),
                request.appName(), orDefault(request.namespace(), "public"));
        return ApiResult.ok(batchReleaseService.startBatch(appId, request.version(), request.batchTotal(),
                actor.getName()));
    }

    @PostMapping("/batch/{releaseId}/advance")
    public ApiResult<Map<String, Object>> advanceBatch(@PathVariable long releaseId, Principal actor) {
        return ApiResult.ok(batchReleaseService.advanceBatch(releaseId, actor.getName()));
    }

    @PostMapping("/batch/{releaseId}/abort")
    public ApiResult<Map<String, Object>> abortBatch(@PathVariable long releaseId,
                                                       @RequestBody BatchAbortRequest request, Principal actor) {
        return ApiResult.ok(batchReleaseService.abortBatch(releaseId, request.reason(), actor.getName()));
    }

    @GetMapping("/batch/releases")
    public ApiResult<List<Map<String, Object>>> batchReleases(@RequestParam String appName,
                                                              @RequestParam(defaultValue = "default") String tenant,
                                                              @RequestParam(defaultValue = "prod") String env,
                                                              @RequestParam(defaultValue = "public") String namespace,
                                                              Principal actor) {
        tenantGuard.requireRead(tenant, actor.getName());
        long appId = configService.appId(tenant, env, appName, namespace);
        return ApiResult.ok(batchReleaseService.listBatches(appId));
    }

    @PostMapping("/clients/report")
    public ApiResult<Map<String, Object>> clientReport(@RequestBody ClientReportRequest request, Principal actor) {
        String tenant = orDefault(request.tenant(), "default");
        tenantGuard.requireWrite(tenant, actor.getName());
        long appId = configService.appId(tenant, orDefault(request.env(), "prod"),
                request.appName(), orDefault(request.namespace(), "public"));
        clientInstanceService.report(appId, request.clientId(), request.ip(), request.currentVersion());
        return ApiResult.ok(Map.of("clientId", request.clientId(), "reported", true));
    }

    @GetMapping("/clients/verify")
    public ApiResult<Map<String, Object>> verifyClients(@RequestParam String appName, @RequestParam long targetVersion,
                                                        @RequestParam(defaultValue = "default") String tenant,
                                                        @RequestParam(defaultValue = "prod") String env,
                                                        @RequestParam(defaultValue = "public") String namespace,
                                                        Principal actor) {
        tenantGuard.requireRead(tenant, actor.getName());
        long appId = configService.appId(tenant, env, appName, namespace);
        return ApiResult.ok(clientInstanceService.verifyEffective(appId, targetVersion));
    }

    @GetMapping("/clients")
    public ApiResult<Map<String, Object>> listClients(@RequestParam String appName,
                                                      @RequestParam(defaultValue = "default") String tenant,
                                                      @RequestParam(defaultValue = "prod") String env,
                                                      @RequestParam(defaultValue = "public") String namespace,
                                                      Principal actor) {
        tenantGuard.requireRead(tenant, actor.getName());
        long appId = configService.appId(tenant, env, appName, namespace);
        return ApiResult.ok(Map.of("distribution", clientInstanceService.versionDistribution(appId),
                "clients", clientInstanceService.list(appId)));
    }

    @PostMapping("/tenants/members")
    public ApiResult<Map<String, Object>> grantMember(@RequestBody MemberGrantRequest request, Principal actor) {
        tenantGuard.grant(request.tenant(), actor.getName(), request.operator(), request.role());
        return ApiResult.ok(Map.of("tenant", request.tenant(), "operator", request.operator(), "granted", true));
    }

    @GetMapping("/tenants/members")
    public ApiResult<List<Map<String, Object>>> listMembers(@RequestParam String tenant, Principal actor) {
        return ApiResult.ok(tenantGuard.members(tenant, actor.getName()));
    }

    /** C-P3 观测接口：长轮询活跃数、唤醒/超时计数、发布与 Redis 降级计数。 */
    @GetMapping("/metrics")
    public ApiResult<Map<String, Object>> metrics() {
        Map<String, Object> out = new LinkedHashMap<>(configMetrics.snapshot());
        out.put("activeLongPollListeners", longPollingService.activeListeners());
        return ApiResult.ok(out);
    }
}
