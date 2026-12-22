package lab.rocketmq;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.client.producer.TransactionListener;
import org.apache.rocketmq.client.producer.TransactionMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.tools.admin.DefaultMQAdminExt;
import org.apache.rocketmq.common.TopicConfig;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * E15：RocketMQ 5.3.1 事务消息与对比实验（真实 NameServer 9876 + Broker 10911）。
 *
 * 验证：
 * 1. 普通消息 produce → push consumer 收到；
 * 2. 事务消息 COMMIT：sendMessageInTransaction 返回 COMMIT → 消费端收到；
 * 3. 事务消息 ROLLBACK：半消息回滚 → 消费端收不到（验证半消息对消费者不可见）；
 * 4. 事务消息 UNKNOWN → Broker 回查 checkLocalTransaction → 返回 COMMIT → 消费端收到；
 * 5. 事务消息 UNKNOWN → 回查返回 ROLLBACK → 消费端收不到。
 *
 * 依赖外部脚本 tools/verify-e15-rocketmq.ps1 启动 NameServer/Broker；不伪造结果。
 */
public final class TransactionMessageLab {
    private static final String NAMESRV = System.getProperty("rmq.namesrv", "127.0.0.1:9876");
    private static final String TOPIC = "lab-e15-tx-" + System.currentTimeMillis();
    private static final String GROUP_PRODUCER = "lab-e15-producer-" + System.currentTimeMillis();
    private static final String GROUP_CONSUMER = "lab-e15-consumer-" + System.currentTimeMillis();

    private static final Map<String, Integer> LOCAL_TX_STATE = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> CHECK_COUNTS = new ConcurrentHashMap<>();
    private static final Map<String, CountDownLatch> LATCHES = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> RECEIVED = new ConcurrentHashMap<>();

    private TransactionMessageLab() { }

    public static void main(String[] args) throws Exception {
        createTopic();
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer(GROUP_CONSUMER);
        consumer.setNamesrvAddr(NAMESRV);
        consumer.setConsumeFromWhere(org.apache.rocketmq.common.consumer.ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.subscribe(TOPIC, "*");
        consumer.registerMessageListener((List<MessageExt> msgs, org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext ctx) -> {
            for (MessageExt msg : msgs) {
                String key = msg.getKeys();
                RECEIVED.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
                CountDownLatch latch = LATCHES.get(key);
                if (latch != null) {
                    latch.countDown();
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        consumer.start();

        TransactionMQProducer txProducer = new TransactionMQProducer(GROUP_PRODUCER);
        txProducer.setNamesrvAddr(NAMESRV);
        txProducer.setTransactionListener(new TransactionListener() {
            @Override
            public LocalTransactionState executeLocalTransaction(Message msg, Object arg) {
                String key = msg.getKeys();
                Integer state = LOCAL_TX_STATE.get(key);
                return state == null ? LocalTransactionState.UNKNOW : LocalTransactionState.values()[state];
            }

            @Override
            public LocalTransactionState checkLocalTransaction(MessageExt msg) {
                String key = msg.getKeys();
                CHECK_COUNTS.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
                Integer state = LOCAL_TX_STATE.get(key);
                return state == null ? LocalTransactionState.UNKNOW : LocalTransactionState.values()[state];
            }
        });
        txProducer.start();

        DefaultMQProducer producer = new DefaultMQProducer(GROUP_PRODUCER);
        producer.setNamesrvAddr(NAMESRV);
        producer.start();

        try {
            // 1. 普通消息
            CountDownLatch normalLatch = newLatch("normal-1");
            SendResult normalSend = producer.send(new Message(TOPIC, "normal", "normal-1", "hello".getBytes(StandardCharsets.UTF_8)));
            boolean normalOk = normalSend.getSendStatus() == SendStatus.SEND_OK;
            boolean normalReceived = await(normalLatch, 10_000);

            // 2. 事务消息 COMMIT
            CountDownLatch commitLatch = newLatch("tx-commit-1");
            LOCAL_TX_STATE.put("tx-commit-1", LocalTransactionState.COMMIT_MESSAGE.ordinal());
            SendResult commitSend = txProducer.sendMessageInTransaction(
                    new Message(TOPIC, "tx", "tx-commit-1", "commit-body".getBytes(StandardCharsets.UTF_8)), null);
            boolean commitSendOk = commitSend != null && commitSend.getSendStatus() == SendStatus.SEND_OK;
            boolean commitReceived = await(commitLatch, 10_000);

            // 3. 事务消息 ROLLBACK
            CountDownLatch rollbackLatch = newLatch("tx-rollback-1");
            LOCAL_TX_STATE.put("tx-rollback-1", LocalTransactionState.ROLLBACK_MESSAGE.ordinal());
            SendResult rollbackSend = txProducer.sendMessageInTransaction(
                    new Message(TOPIC, "tx", "tx-rollback-1", "rollback-body".getBytes(StandardCharsets.UTF_8)), null);
            boolean rollbackSendOk = rollbackSend != null;
            boolean rollbackReceived = await(rollbackLatch, 5_000);

            // 4. 事务消息 UNKNOWN → 回查 → COMMIT
            CountDownLatch checkCommitLatch = newLatch("tx-check-commit-1");
            LOCAL_TX_STATE.put("tx-check-commit-1", LocalTransactionState.UNKNOW.ordinal());
            SendResult checkCommitSend = txProducer.sendMessageInTransaction(
                    new Message(TOPIC, "tx", "tx-check-commit-1", "check-commit".getBytes(StandardCharsets.UTF_8)), null);
            // 回查阶段把状态改成 COMMIT（模拟本地事务最终确认）
            Thread.sleep(200);
            LOCAL_TX_STATE.put("tx-check-commit-1", LocalTransactionState.COMMIT_MESSAGE.ordinal());
            boolean checkCommitReceived = await(checkCommitLatch, 30_000);
            int checkCount = CHECK_COUNTS.getOrDefault("tx-check-commit-1", new AtomicInteger()).get();

            // 5. 事务消息 UNKNOWN → 回查 → ROLLBACK
            CountDownLatch checkRollbackLatch = newLatch("tx-check-rollback-1");
            LOCAL_TX_STATE.put("tx-check-rollback-1", LocalTransactionState.UNKNOW.ordinal());
            txProducer.sendMessageInTransaction(
                    new Message(TOPIC, "tx", "tx-check-rollback-1", "check-rollback".getBytes(StandardCharsets.UTF_8)), null);
            Thread.sleep(200);
            LOCAL_TX_STATE.put("tx-check-rollback-1", LocalTransactionState.ROLLBACK_MESSAGE.ordinal());
            boolean checkRollbackReceived = await(checkRollbackLatch, 35_000);
            int checkRollbackCount = CHECK_COUNTS.getOrDefault("tx-check-rollback-1", new AtomicInteger()).get();

            System.out.printf("E15 normalSend=%s normalReceived=%s commitSend=%s commitReceived=%s rollbackSend=%s rollbackReceived=%s checkCommitReceived=%s checkCount=%d checkRollbackReceived=%s checkRollbackCount=%d%n",
                    normalOk, normalReceived, commitSendOk, commitReceived, rollbackSendOk, rollbackReceived,
                    checkCommitReceived, checkCount, checkRollbackReceived, checkRollbackCount);

            boolean ok = check("normalSendOk", normalOk, "status=" + normalSend.getSendStatus());
            ok &= check("normalReceived", normalReceived, "latch=" + normalReceived);
            ok &= check("txCommitSendOk", commitSendOk, "status=" + (commitSend == null ? "null" : commitSend.getSendStatus()));
            ok &= check("txCommitReceived", commitReceived, "latch=" + commitReceived);
            ok &= check("txRollbackNotReceived", rollbackSendOk && !rollbackReceived, "received=" + rollbackReceived);
            ok &= check("txCheckCommitReceived", checkCommitReceived && checkCount >= 1,
                    "received=" + checkCommitReceived + " checkCount=" + checkCount);
            ok &= check("txCheckRollbackNotReceived", !checkRollbackReceived && checkRollbackCount >= 1,
                    "received=" + checkRollbackReceived + " checkCount=" + checkRollbackCount);
            System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E15");
            System.exit(ok ? 0 : 1);
        } finally {
            txProducer.shutdown();
            producer.shutdown();
            consumer.shutdown();
        }
    }

    /** 主动创建 topic 并等待路由可用（autoCreateTopicEnable 依赖 broker 定时注册，首次发送会 No route info）。 */
    private static void createTopic() throws Exception {
        DefaultMQAdminExt admin = new DefaultMQAdminExt();
        admin.setNamesrvAddr(NAMESRV);
        admin.start();
        try {
            TopicConfig config = new TopicConfig();
            config.setTopicName(TOPIC);
            config.setReadQueueNums(4);
            config.setWriteQueueNums(4);
            config.setPerm(6);
            admin.createAndUpdateTopicConfig("127.0.0.1:10911", config);
            // 等待路由刷新
            long deadline = System.currentTimeMillis() + 15_000;
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(500);
                try {
                    admin.examineTopicRouteInfo(TOPIC);
                    break;
                } catch (Exception ignored) {
                    // retry
                }
            }
        } finally {
            admin.shutdown();
        }
    }

    private static CountDownLatch newLatch(String key) {
        CountDownLatch latch = new CountDownLatch(1);
        LATCHES.put(key, latch);
        return latch;
    }

    private static boolean await(CountDownLatch latch, long timeoutMs) throws InterruptedException {
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS);
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}