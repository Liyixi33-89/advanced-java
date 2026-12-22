package lab.kafka;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartitionInfo;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * E13：Kafka 多副本与 broker 宕机演练（3 节点 KRaft，rf=3、min.insync.replicas=2、3 分区）。
 * 验证：
 * 1. 初始 ISR = 3；
 * 2. 杀掉一个 broker 后 ISR 收缩、分区完成 leader 切换；
 * 3. 宕机期间 acks=all 仍可写入（2 个 ISR >= min.insync.replicas=2）；
 * 4. 全部消息可被消费（不丢）；
 * 5. 重启 broker 后 ISR 恢复为 3。
 * 依赖外部脚本 verify-e13-kafka-replicas.ps1 启动 3 节点集群；不伪造结果。
 */
public final class KafkaReplicaFailoverLab {
    private static final String BOOTSTRAP = System.getProperty("kafka.bootstrap",
            "127.0.0.1:19092,127.0.0.1:19094,127.0.0.1:19096");
    private static final String TOPIC = "lab-e13-replicas-" + System.currentTimeMillis();
    private static final int PARTITIONS = 3;
    private static final int BEFORE_KILL = 100;
    private static final int AFTER_KILL = 100;
    private static final String QUORUM_DIR = System.getProperty("kafka.quorum.dir", "");
    private static final String KAFKA_HOME = System.getProperty("kafka.home", "");

    private KafkaReplicaFailoverLab() { }

    public static void main(String[] args) throws Exception {
        Process restarted = null;
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", BOOTSTRAP))) {
            admin.createTopics(List.of(new NewTopic(TOPIC, PARTITIONS, (short) 3)
                    .configs(Map.of("min.insync.replicas", "2")))).all().get(30, TimeUnit.SECONDS);
            System.out.println("E13 topic=" + TOPIC + " partitions=" + PARTITIONS + " rf=3 min.insync.replicas=2");

            boolean initialIsr3 = waitForIsr(admin, 3, 30_000);
            System.out.println("E13 initialIsr3=" + initialIsr3);

            int producedBefore = produce(BEFORE_KILL);
            System.out.println("E13 producedBefore=" + producedBefore);

            // 杀掉 node1（pid 来自脚本写入的 broker.pid）
            long killPid = readPid(1);
            boolean killed = ProcessHandle.of(killPid).map(h -> {
                h.destroyForcibly();
                return true;
            }).orElse(false);
            System.out.println("E13 killedPid=" + killPid + " killed=" + killed);

            boolean isrShrunk = waitForIsr(admin, 2, 60_000);
            boolean leaderMoved = waitForLeaderNotNode1(admin, 60_000);
            System.out.println("E13 isrShrunkTo2=" + isrShrunk + " leaderMovedOffNode1=" + leaderMoved);

            // 宕机期间继续 acks=all 写入：2 个 ISR 满足 min.insync.replicas=2
            long afterKillStart = System.currentTimeMillis();
            int producedAfter = produce(AFTER_KILL);
            long afterKillMs = System.currentTimeMillis() - afterKillStart;
            System.out.println("E13 producedAfterKill=" + producedAfter + " afterKillMs=" + afterKillMs);

            // 消费全部消息：确认 100 + 100 条都在（不丢）
            int consumed = consumeAll(BEFORE_KILL + AFTER_KILL);
            System.out.println("E13 consumedTotal=" + consumed + " expected=" + (BEFORE_KILL + AFTER_KILL));

            // 重启 node1：脚本传入 kafka.home 与 quorum 目录时用 ProcessBuilder 拉起同配置节点
            boolean restartedOk = false;
            boolean isrRestored = false;
            if (!QUORUM_DIR.isBlank() && !KAFKA_HOME.isBlank()) {
                Path nodeDir = Path.of(QUORUM_DIR, "node1");
                String libs = KAFKA_HOME + "\\libs\\*";
                restarted = new ProcessBuilder("java", "-cp", libs, "kafka.Kafka",
                        nodeDir.resolve("server.properties").toString())
                        .redirectOutput(nodeDir.resolve("broker-restart.out").toFile())
                        .redirectError(nodeDir.resolve("broker-restart.err").toFile())
                        .start();
                Files.writeString(nodeDir.resolve("broker.pid"), String.valueOf(restarted.pid()));
                restartedOk = true;
                isrRestored = waitForIsr(admin, 3, 90_000);
            }
            System.out.println("E13 restartedNode1=" + restartedOk + " isrRestoredTo3=" + isrRestored);

            boolean ok = check("initialIsr3", initialIsr3, "isr=" + initialIsr3);
            ok &= check("producedBefore", producedBefore == BEFORE_KILL, "produced=" + producedBefore);
            ok &= check("killedNode1", killed, "pid=" + killPid);
            ok &= check("isrShrunkTo2", isrShrunk, "isr=" + isrShrunk);
            ok &= check("leaderMovedOffNode1", leaderMoved, "leaderMoved=" + leaderMoved);
            ok &= check("produceAfterKillWithAcksAll", producedAfter == AFTER_KILL, "produced=" + producedAfter);
            ok &= check("allMessagesConsumed", consumed == BEFORE_KILL + AFTER_KILL, "consumed=" + consumed);
            ok &= check("isrRestoredTo3", !restartedOk || isrRestored, "isrRestored=" + isrRestored);
            System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E13");
            System.exit(ok ? 0 : 1);
        } finally {
            if (restarted != null) {
                restarted.destroyForcibly();
            }
        }
    }

    private static int produce(int count) throws Exception {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, BOOTSTRAP);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        props.put(ProducerConfig.RETRIES_CONFIG, "3");
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, "15000");
        props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, "5000");
        props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, "15000");
        int ok = 0;
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            List<Future<RecordMetadata>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(producer.send(new ProducerRecord<>(TOPIC, "k-" + i, "v-" + i)));
            }
            for (Future<RecordMetadata> f : futures) {
                try {
                    f.get(20, TimeUnit.SECONDS);
                    ok++;
                } catch (Exception e) {
                    System.out.println("E13 produce failed: " + e.getMessage());
                }
            }
        }
        return ok;
    }

    private static int consumeAll(int expected) throws Exception {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, BOOTSTRAP);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "lab-e13-" + System.nanoTime());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        int count = 0;
        long deadline = System.currentTimeMillis() + 60_000;
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(TOPIC));
            while (System.currentTimeMillis() < deadline && count < expected) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(300));
                for (ConsumerRecord<String, String> ignored : records) {
                    count++;
                }
                if (!records.isEmpty()) {
                    consumer.commitSync();
                }
            }
        }
        return count;
    }

    /** 等待所有分区 ISR 大小等于 target（<=target 的收缩场景单独判断）。 */
    private static boolean waitForIsr(Admin admin, int target, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        boolean shrink = target < 3;
        while (System.currentTimeMillis() < deadline) {
            List<TopicPartitionInfo> parts = describe(admin);
            boolean allMatch = !parts.isEmpty();
            for (TopicPartitionInfo p : parts) {
                int isr = p.isr().size();
                if (shrink ? isr > target : isr != target) {
                    allMatch = false;
                    break;
                }
            }
            if (allMatch) {
                return true;
            }
            Thread.sleep(500);
        }
        return false;
    }

    private static boolean waitForLeaderNotNode1(Admin admin, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            List<TopicPartitionInfo> parts = describe(admin);
            boolean ok = !parts.isEmpty();
            for (TopicPartitionInfo p : parts) {
                if (p.leader() == null || p.leader().id() == 1) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                return true;
            }
            Thread.sleep(500);
        }
        return false;
    }

    private static List<TopicPartitionInfo> describe(Admin admin) {
        try {
            TopicDescription desc = admin.describeTopics(List.of(TOPIC)).allTopicNames().get(5, TimeUnit.SECONDS)
                    .get(TOPIC);
            return desc.partitions();
        } catch (Exception e) {
            return List.of();
        }
    }

    private static long readPid(int node) throws Exception {
        Path pidFile = Path.of(QUORUM_DIR, "node" + node, "broker.pid");
        return Long.parseLong(Files.readString(pidFile).trim());
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}