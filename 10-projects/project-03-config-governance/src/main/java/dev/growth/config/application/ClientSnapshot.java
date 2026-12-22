package dev.growth.config.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * C-P1 客户端 SDK 最小实现：
 * - 拉取远端配置 → 原子写本地快照（tmp + move）；
 * - 配置中心不可用时读本地快照兜底；
 * - md5 比较增量更新。
 * 不引入 HTTP 客户端依赖，fetch 通过函数注入（生产中为真实 HTTP 调用）。
 */
public class ClientSnapshot {
    private final Path snapshotFile;
    private Map<String, String> values = new LinkedHashMap<>();
    private Map<String, String> md5 = new LinkedHashMap<>();
    private long version;

    public ClientSnapshot(Path snapshotFile) {
        this.snapshotFile = snapshotFile;
    }

    /** 从远端拉取（函数注入）并原子写快照；远端失败返回 false，不覆盖现有快照。 */
    public boolean refresh(Fetcher fetcher) {
        try {
            Map<String, Object> remote = fetcher.fetch(md5);
            if (remote == null) {
                return false;
            }
            apply(remote);
            writeAtomically();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private void apply(Map<String, Object> remote) {
        Object v = remote.get("values");
        Object m = remote.get("md5");
        if (v instanceof Map<?, ?> map) {
            values = new LinkedHashMap<>();
            map.forEach((k, val) -> values.put(String.valueOf(k), String.valueOf(val)));
        }
        if (m instanceof Map<?, ?> map) {
            md5 = new LinkedHashMap<>();
            map.forEach((k, val) -> md5.put(String.valueOf(k), String.valueOf(val)));
        }
        Object ver = remote.get("version");
        if (ver instanceof Number n) {
            version = n.longValue();
        }
    }

    /** 配置中心不可达时，从本地快照文件恢复（启动兜底）。 */
    public boolean loadSnapshot() {
        if (!Files.exists(snapshotFile)) {
            return false;
        }
        try {
            Map<String, String> loaded = new LinkedHashMap<>();
            long ver = 0;
            for (String line : Files.readAllLines(snapshotFile, StandardCharsets.UTF_8)) {
                if (line.startsWith("#version=")) {
                    ver = Long.parseLong(line.substring("#version=".length()).trim());
                    continue;
                }
                int idx = line.indexOf('=');
                if (idx > 0) {
                    loaded.put(line.substring(0, idx), line.substring(idx + 1));
                }
            }
            values = loaded;
            md5.clear();
            loaded.forEach((k, v) -> md5.put(k, ConfigService.md5(v)));
            version = ver;
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    public void writeAtomically() {
        try {
            if (snapshotFile.getParent() != null) {
                Files.createDirectories(snapshotFile.getParent());
            }
            StringBuilder sb = new StringBuilder();
            sb.append("#version=").append(version).append('\n');
            values.forEach((k, v) -> sb.append(k).append('=').append(v).append('\n'));
            Path tmp = snapshotFile.resolveSibling(snapshotFile.getFileName() + ".tmp");
            Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
            Files.move(tmp, snapshotFile, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("failed to write snapshot", e);
        }
    }

    public String get(String key) {
        return values.get(key);
    }

    public Map<String, String> values() {
        return new LinkedHashMap<>(values);
    }

    public Map<String, String> md5() {
        return new LinkedHashMap<>(md5);
    }

    public long version() {
        return version;
    }

    @FunctionalInterface
    public interface Fetcher {
        /** 返回 {values, md5, version}；null 表示不可用。 */
        Map<String, Object> fetch(Map<String, String> clientMd5);
    }
}