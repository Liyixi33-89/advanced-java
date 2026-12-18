package lab.redis;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * E09：用 Redis 协议验证缓存热点、空值缓存/穿透防护与 TTL。
 * 使用纯 JDK Socket 实现 minimal RESP 客户端，不引入第三方 Java 依赖。
 * 需要本地 Redis 在 127.0.0.1:6379 运行（本机已验证可用）。
 */
public final class RedisCacheLab {
    private static final String REDIS_HOST = System.getProperty("redis.host", "127.0.0.1");
    private static final int REDIS_PORT = Integer.getInteger("redis.port", 6379);

    private RedisCacheLab() { }

    public static void main(String[] args) throws Exception {
        try (RedisClient client = new RedisClient(REDIS_HOST, REDIS_PORT)) {
            String ping = client.command("PING");
            String ttlKey = "lab:e09:ttl";
            client.command("SET", ttlKey, "hot", "EX", "2");
            if (!"PONG".equals(ping)) {
                throw new IllegalStateException("Redis PING failed: " + ping);
            }
            // 1) 热点读取：相同 key 命中同一值
            String stockKey = "lab:e09:stock";
            client.command("SET", stockKey, "100");
            client.command("DECR", stockKey);
            String afterDecr = client.command("GET", stockKey);
            // 2) 空值缓存防穿透：缓存负结果
            String emptyKey = "lab:e09:missing";
            client.command("SET", emptyKey, "__NULL__", "EX", "60");
            String empty = client.command("GET", emptyKey);
            // 3) 热点 key 的 TTL 必须存在，防止永不过期
            Long ttl = Long.parseLong(client.command("TTL", ttlKey));
            boolean ok = check("hitAndAtomicDecrement", "99".equals(afterDecr), "stock=" + afterDecr);
            ok &= check("negativeCache", "__NULL__".equals(empty), "missing=" + empty);
            ok &= check("ttlSet", ttl > 0 && ttl <= 2, "ttl=" + ttl);
            client.command("DEL", stockKey, ttlKey, emptyKey);
            System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E09");
            System.exit(ok ? 0 : 1);
        }
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }

    /** 极简 RESP 客户端：仅支持字符串数组命令，用于实验。 */
    private static final class RedisClient implements AutoCloseable {
        private final Socket socket;
        private final BufferedWriter out;
        private final BufferedReader in;

        RedisClient(String host, int port) throws Exception {
            socket = new Socket(host, port);
            socket.setSoTimeout(3000);
            out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        }

        String command(String... parts) throws Exception {
            out.write("*" + parts.length + "\r\n");
            for (String p : parts) {
                out.write("$" + p.getBytes(StandardCharsets.UTF_8).length + "\r\n" + p + "\r\n");
            }
            out.flush();
            return readReply();
        }

        private String readReply() throws Exception {
            String line = in.readLine();
            if (line == null) return null;
            char type = line.charAt(0);
            if (type == '+' || type == ':') return line.substring(1);
            if (type == '-') throw new IllegalStateException("Redis error: " + line);
            if (type == '$') {
                int len = Integer.parseInt(line.substring(1));
                if (len < 0) return null;
                char[] buf = new char[len];
                in.read(buf, 0, len);
                in.readLine();
                return new String(buf);
            }
            throw new IllegalStateException("Unsupported RESP reply: " + line);
        }

        @Override
        public void close() throws Exception {
            socket.close();
        }
    }
}