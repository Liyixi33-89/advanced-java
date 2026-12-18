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
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * E10：真实 Kafka 4.1.2 单节点 KRaft 集群上的分区、延迟与消费积压实验。
 * 运行前 Kafka 需在 127.0.0.1:9092。
 */
public final class KafkaBacklogLab {
    private static final String BOOTSTRAP = System.getProperty("kafka.bootstrap", "127.0.0.1:9092");
    private static final String TOPIC = "lab-e10-backlog-" + System.currentTimeMillis();
    private static final int MESSAGES = 300;
    private static final int PARTITIONS = 3;
    private static final long PROCESS_MS = 30;

    private KafkaBacklogLab() { }

    public static void main(String[] args) throws Exception {
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", BOOTSTRAP))) {
            admin.createTopics(List.of(new NewTopic(TOPIC, PARTITIONS, (short) 1))).all().get();
            TopicDescription desc = admin.describeTopics(List.of(TOPIC)).allTopicNames().get().get(TOPIC);
            System.out.println("E10 topic=" + TOPIC + " partitions=" + desc.partitions().size());

            long produceStart = System.nanoTime();
            try (KafkaProducer<String, String> producer = new KafkaProducer<>(producerProps())) {
                for (int i = 0; i < MESSAGES; i++) {
                    producer.send(new ProducerRecord<>(TOPIC, "key-" + i, "value-" + i));
                }
                producer.flush();
            }
            long produceMs = (System.nanoTime() - produceStart) / 1_000_000;

            // 1 个消费者处理 300 条、每条 30ms：理论约 9.3 秒
            AtomicInteger slow = new AtomicInteger();
            long slowStart = System.nanoTime();
            consume(1, PROCESS_MS, slow);
            long slowMs = (System.nanoTime() - slowStart) / 1_000_000;

            // 3 个消费者（对应 3 分区）同样处理 300 条，吞吐应明显提升
            AtomicInteger fast = new AtomicInteger();
            long fastStart = System.nanoTime();
            consume(PARTITIONS, PROCESS_MS, fast);
            long fastMs = (System.nanoTime() - fastStart) / 1_000_000;

            System.out.printf("E10 messages=%d partitions=%d produceMs=%d singleConsumerMs=%d singleConsumed=%d multiConsumerMs=%d multiConsumed=%d%n",
                    MESSAGES, PARTITIONS, produceMs, slowMs, slow.get(), fastMs, fast.get());

            boolean ok = check("topicPartitions", desc.partitions().size() == PARTITIONS,
                    "partitions=" + desc.partitions().size());
            ok &= check("singleConsumerProcessedAll", slow.get() == MESSAGES, "processed=" + slow.get());
            ok &= check("multiConsumerProcessedAll", fast.get() == MESSAGES, "processed=" + fast.get());
            ok &= check("partitionParallelismSpeedsUp", fastMs < slowMs,
                    "singleMs=" + slowMs + " multiMs=" + fastMs);
            // 不在 Windows 上调用 deleteTopics：已知 Kafka 4.1 Windows 清理日志会触发 LogDirFailure。
            System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E10");
            System.exit(ok ? 0 : 1);
        }
    }

    private static void consume(int consumers, long processMs, AtomicInteger processed) throws Exception {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, BOOTSTRAP);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "lab-e10-" + System.nanoTime());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        Thread[] threads = new Thread[consumers];
        final boolean[] failed = {false};
        for (int c = 0; c < consumers; c++) {
            threads[c] = new Thread(() -> {
                try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
                    consumer.subscribe(List.of(TOPIC));
                    long deadline = System.currentTimeMillis() + 40_000;
                    while (System.currentTimeMillis() < deadline && processed.get() < MESSAGES) {
                        ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(200));
                        for (ConsumerRecord<String, String> ignored : records) {
                            if (processed.get() >= MESSAGES) break;
                            if (processMs > 0) Thread.sleep(processMs);
                            processed.incrementAndGet();
                        }
                        if (!records.isEmpty()) {
                            consumer.commitSync();
                        }
                    }
                } catch (Exception e) {
                    failed[0] = true;
                }
            });
            threads[c].start();
        }
        for (Thread t : threads) t.join(45_000);
        if (failed[0]) throw new IllegalStateException("consumer failed");
    }

    private static Properties producerProps() {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, BOOTSTRAP);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        return props;
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}