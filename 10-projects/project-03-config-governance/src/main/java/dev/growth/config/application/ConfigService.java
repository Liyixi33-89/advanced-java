package dev.growth.config.application;

import dev.growth.config.common.BizException;
import dev.growth.config.common.ConfigEventBus;
import dev.growth.config.domain.ConfigRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ConfigService {
    private final ConfigRepository repository;
    private final ConfigEventBus eventBus;

    public ConfigService(ConfigRepository repository, ConfigEventBus eventBus) {
        this.repository = repository;
        this.eventBus = eventBus;
    }

    public long ensureApp(String tenant, String env, String appName, String namespace) {
        return repository.ensureApp(tenant, env, appName, namespace);
    }

    public long appId(String tenant, String env, String appName, String namespace) {
        Map<String, Object> app = repository.findApp(tenant, env, appName, namespace);
        if (app == null) {
            throw new BizException("2001", "应用不存在");
        }
        return ((Number) app.get("id")).longValue();
    }

    /** 写入草稿（不生效），返回 md5。 */
    @Transactional
    public String saveDraft(String tenant, String env, String appName, String namespace,
                            String key, String value, String type, String operator) {
        if (key == null || key.isBlank()) {
            throw new BizException("1001", "配置 key 不能为空");
        }
        long appId = repository.ensureApp(tenant, env, appName, namespace);
        String md5 = md5(value);
        String op = operator == null || operator.isBlank() ? "anonymous" : operator;
        repository.upsertDraft(appId, key, value, type == null ? "STRING" : type, md5, op);
        repository.insertAudit(tenant, env, appName, "SAVE_DRAFT", key, null, value, op);
        return md5;
    }

    /** 发布：把草稿写入生效配置并生成不可变版本快照；版本单调递增。 */
    @Transactional
    public Map<String, Object> publish(String tenant, String env, String appName, String namespace, String operator) {
        long appId = appId(tenant, env, appName, namespace);
        List<Map<String, Object>> drafts = repository.listDraft(appId);
        if (drafts.isEmpty()) {
            throw new BizException("2002", "没有可发布的草稿");
        }
        String op = operator == null || operator.isBlank() ? "anonymous" : operator;
        long versionId = repository.createVersion(appId, "DRAFT", op);
        long version = latestVersion(appId);
        for (Map<String, Object> draft : drafts) {
            repository.upsertEffective(appId, String.valueOf(draft.get("config_key")),
                    String.valueOf(draft.get("config_value")), String.valueOf(draft.get("value_type")),
                    String.valueOf(draft.get("md5")), version);
        }
        writeSnapshot(versionId, appId);
        repository.publishVersion(versionId);
        for (Map<String, Object> draft : drafts) {
            repository.deleteDraft(appId, String.valueOf(draft.get("config_key")));
        }
        repository.insertAudit(tenant, env, appName, "PUBLISH", "v" + version, null,
                String.valueOf(drafts.size()), op);
        notifyAfterCommit(appId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", version);
        out.put("publishedKeys", drafts.size());
        return out;
    }

    /** 回滚：以历史版本的快照创建一个新版本（历史版本不可变，可追溯）。 */
    @Transactional
    public Map<String, Object> rollback(String tenant, String env, String appName, String namespace,
                                        long targetVersion, String operator) {
        long appId = appId(tenant, env, appName, namespace);
        Map<String, Object> target = repository.findVersion(appId, targetVersion);
        if (target == null) {
            throw new BizException("2001", "目标版本不存在");
        }
        long targetVersionId = ((Number) target.get("id")).longValue();
        List<Map<String, Object>> snapshot = repository.listSnapshot(targetVersionId);
        if (snapshot.isEmpty()) {
            throw new BizException("2002", "目标版本无可回滚快照");
        }
        String op = operator == null || operator.isBlank() ? "anonymous" : operator;
        long versionId = repository.createVersion(appId, "DRAFT", op);
        long newVersion = latestVersion(appId);
        for (Map<String, Object> row : snapshot) {
            repository.upsertEffective(appId, String.valueOf(row.get("config_key")),
                    String.valueOf(row.get("config_value")), "STRING", String.valueOf(row.get("md5")), newVersion);
        }
        writeSnapshot(versionId, appId);
        repository.publishVersion(versionId);
        repository.insertAudit(tenant, env, appName, "ROLLBACK", "v" + newVersion + "<-v" + targetVersion,
                null, null, op);
        notifyAfterCommit(appId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", newVersion);
        out.put("rolledBackFrom", targetVersion);
        return out;
    }

    private void notifyAfterCommit(long appId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                eventBus.publish(appId);
            }
        });
    }

    private void writeSnapshot(long versionId, long appId) {
        for (Map<String, Object> item : repository.listItems(appId)) {
            repository.insertSnapshot(versionId, String.valueOf(item.get("config_key")),
                    String.valueOf(item.get("config_value")), String.valueOf(item.get("md5")));
        }
    }

    private long latestVersion(long appId) {
        List<Map<String, Object>> versions = repository.listVersions(appId);
        return versions.isEmpty() ? 0 : ((Number) versions.get(0).get("version")).longValue();
    }

    /** 当前生效版本号（供版本追赶判断：客户端报告的 version 落后 → 立即追赶）。 */
    public long latestVersionOf(long appId) {
        return latestVersion(appId);
    }

    public List<Map<String, Object>> versions(String tenant, String env, String appName, String namespace) {
        return repository.listVersions(appId(tenant, env, appName, namespace));
    }

    /** 两版本 Diff：返回 added/removed/changed。 */
    public Map<String, Object> diff(String tenant, String env, String appName, String namespace,
                                    long fromVersion, long toVersion) {
        long appId = appId(tenant, env, appName, namespace);
        Map<String, String> from = snapshotMap(appId, fromVersion);
        Map<String, String> to = snapshotMap(appId, toVersion);
        List<String> added = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        List<Map<String, Object>> changed = new ArrayList<>();
        for (Map.Entry<String, String> e : to.entrySet()) {
            if (!from.containsKey(e.getKey())) {
                added.add(e.getKey());
            } else if (!from.get(e.getKey()).equals(e.getValue())) {
                Map<String, Object> change = new LinkedHashMap<>();
                change.put("key", e.getKey());
                change.put("from", from.get(e.getKey()));
                change.put("to", e.getValue());
                changed.add(change);
            }
        }
        for (String key : from.keySet()) {
            if (!to.containsKey(key)) {
                removed.add(key);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("fromVersion", fromVersion);
        out.put("toVersion", toVersion);
        out.put("added", added);
        out.put("removed", removed);
        out.put("changed", changed);
        return out;
    }

    private Map<String, String> snapshotMap(long appId, long version) {
        Map<String, Object> v = repository.findVersion(appId, version);
        if (v == null) {
            throw new BizException("2001", "版本不存在: " + version);
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map<String, Object> row : repository.listSnapshot(((Number) v.get("id")).longValue())) {
            out.put(String.valueOf(row.get("config_key")), String.valueOf(row.get("config_value")));
        }
        return out;
    }

    /** 客户端全量拉取当前生效配置（含 md5）。 */
    public Map<String, Object> pull(String tenant, String env, String appName, String namespace) {
        long appId = appId(tenant, env, appName, namespace);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("appId", appId);
        out.putAll(pullByAppId(appId));
        return out;
    }

    public Map<String, Object> pullByAppId(long appId) {
        Map<String, String> values = new LinkedHashMap<>();
        Map<String, String> md5s = new LinkedHashMap<>();
        for (Map<String, Object> row : repository.listItems(appId)) {
            String key = String.valueOf(row.get("config_key"));
            values.put(key, String.valueOf(row.get("config_value")));
            md5s.put(key, String.valueOf(row.get("md5")));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", latestVersion(appId));
        out.put("values", values);
        out.put("md5", md5s);
        return out;
    }

    /** 比较客户端 md5 与当前生效 md5，返回变更 key 列表（空表示无变更）。 */
    public List<String> changedKeys(long appId, Map<String, String> clientMd5) {
        Map<String, String> current = new LinkedHashMap<>();
        for (Map<String, Object> row : repository.listItems(appId)) {
            current.put(String.valueOf(row.get("config_key")), String.valueOf(row.get("md5")));
        }
        Set<String> changed = new LinkedHashSet<>();
        for (Map.Entry<String, String> e : current.entrySet()) {
            if (clientMd5 == null || !e.getValue().equals(clientMd5.get(e.getKey()))) {
                changed.add(e.getKey());
            }
        }
        if (clientMd5 != null) {
            for (String clientKey : clientMd5.keySet()) {
                if (!current.containsKey(clientKey)) {
                    changed.add(clientKey);
                }
            }
        }
        return new ArrayList<>(changed);
    }

    public List<Map<String, Object>> audit(String appName) {
        return repository.listAudit(appName);
    }

    public static String md5(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
