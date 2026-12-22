package dev.growth.config.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * C-P1 最小 Redis Pub/Sub 客户端（RESP 协议，仅用 JDK Socket，不引入客户端依赖）。
 * - publish：短连接发送 PUBLISH；
 * - subscribe：专用守护线程阻塞读取订阅消息，回调监听器；
 * - Redis 不可达时降级为仅本地事件（publish 返回 false，不抛异常）。
 * 仅支持本学习场景所需的最小命令（PUBLISH/SUBSCRIBE/PING）；Redis 3.0.504 可用。
 */
@Component
public class RedisPubSub {
    private static final Logger log = LoggerFactory.getLogger(RedisPubSub.class);

    private final String host;
    private final int port;
    private final boolean enabled;
    private final List<MessageListener> listeners = new CopyOnWriteArrayList<>();
    private volatile boolean running;
    private Thread subscriberThread;
    private Socket subscribeSocket;

    public interface MessageListener {
        void onMessage(String channel, String message);
    }

    public RedisPubSub(@Value("${config.redis.host:127.0.0.1}") String host,
                       @Value("${config.redis.port:6379}") int port,
                       @Value("${config.redis.enabled:false}") boolean enabled) {
        this.host = host;
        this.port = port;
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void addListener(MessageListener listener) {
        listeners.add(listener);
    }

    @PostConstruct
    public void start() {
        if (!enabled) {
            return;
        }
        running = true;
        subscriberThread = new Thread(this::subscribeLoop, "redis-sub-" + port);
        subscriberThread.setDaemon(true);
        subscriberThread.start();
    }

    @PreDestroy
    public void stop() {
        running = false;
        try {
            if (subscribeSocket != null) {
                subscribeSocket.close();
            }
        } catch (IOException ignored) {
            // best-effort
        }
        if (subscriberThread != null) {
            subscriberThread.interrupt();
        }
    }

    /** 发布消息；成功返回 true，Redis 不可达返回 false（降级仅本地）。 */
    public boolean publish(String channel, String message) {
        if (!enabled) {
            return false;
        }
        try (Socket socket = new Socket(host, port)) {
            socket.setSoTimeout(2000);
            OutputStream out = socket.getOutputStream();
            out.write(respArray("PUBLISH", channel, message).getBytes(StandardCharsets.UTF_8));
            out.flush();
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String line = reader.readLine();
            return line != null && line.startsWith(":");
        } catch (IOException e) {
            log.warn("redis publish failed (degrade to local only): {}", e.getMessage());
            return false;
        }
    }

    private void subscribeLoop() {
        while (running) {
            try (Socket socket = new Socket(host, port)) {
                this.subscribeSocket = socket;
                OutputStream out = socket.getOutputStream();
                out.write(respArray("SUBSCRIBE", "config:changed").getBytes(StandardCharsets.UTF_8));
                out.flush();
                BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                String line;
                while (running && (line = reader.readLine()) != null) {
                    // 订阅消息格式：*3 / $7 message / $14 config:changed / $... payload
                    if ("message".equals(line)) {
                        String channel = readBulk(reader);
                        String payload = readBulk(reader);
                        for (MessageListener listener : listeners) {
                            try {
                                listener.onMessage(channel, payload);
                            } catch (RuntimeException ex) {
                                log.warn("listener failed: {}", ex.getMessage());
                            }
                        }
                    }
                }
            } catch (IOException e) {
                if (running) {
                    log.warn("redis subscribe disconnected, retry in 1s: {}", e.getMessage());
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }
    }

    /** 读取 RESP bulk string 的值（前一行是 $N 或直接返回值）。 */
    private String readBulk(BufferedReader reader) throws IOException {
        String line = reader.readLine();
        if (line == null) {
            return null;
        }
        if (line.startsWith("$")) {
            return reader.readLine();
        }
        return line.startsWith(":") ? line.substring(1) : line;
    }

    private static String respArray(String... parts) {
        StringBuilder sb = new StringBuilder();
        sb.append("*").append(parts.length).append("\r\n");
        for (String part : parts) {
            byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
            sb.append("$").append(bytes.length).append("\r\n").append(part).append("\r\n");
        }
        return sb.toString();
    }
}