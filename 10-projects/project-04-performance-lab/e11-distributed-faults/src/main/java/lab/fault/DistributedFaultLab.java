package lab.fault;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * E11：纯 JDK 的单机故障语义模型（非真实网络分区）。
 * 覆盖：超时但已执行的请求、幂等重试、旧任期 Fencing Token 被存储拒绝。
 */
public final class DistributedFaultLab {
    private DistributedFaultLab() { }

    public static void main(String[] args) {
        boolean ok = timeoutAfterExecutionAndIdempotentRetry() && fencingRejectsOldLeader();
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E11");
        System.exit(ok ? 0 : 1);
    }

    private static boolean timeoutAfterExecutionAndIdempotentRetry() {
        AtomicInteger balance = new AtomicInteger(1000);
        Map<String, Integer> dedupe = new ConcurrentHashMap<>();
        // 第一次：服务已扣款，但响应丢失导致客户端超时。
        boolean firstResponseLost = charge(balance, dedupe, "pay-001", 100, true);
        // 客户端超时后重试同一业务键：必须不再扣款。
        boolean retry = charge(balance, dedupe, "pay-001", 100, false);
        boolean ok = check("idempotentRetry", !firstResponseLost && retry && balance.get() == 900,
                "balance=" + balance.get() + " expected=900 dedupeSize=" + dedupe.size());
        return ok;
    }

    /** 返回 true 表示响应成功送达；lostResponse=true 时模拟“已执行但响应丢失”。 */
    private static boolean charge(AtomicInteger balance, Map<String, Integer> dedupe,
                                  String idempotencyKey, int amount, boolean lostResponse) {
        if (dedupe.putIfAbsent(idempotencyKey, amount) != null) {
            // 已处理过：返回首次结果，不再扣款
            return !lostResponse;
        }
        Integer current = balance.get();
        if (current < amount) {
            dedupe.remove(idempotencyKey);
            return false;
        }
        balance.set(current - amount);
        return lostResponse ? false : true;
    }

    private static boolean fencingRejectsOldLeader() {
        FencedStore store = new FencedStore();
        long oldLeaderToken = 5;
        long newLeaderToken = 10;
        boolean newWrite = store.write(newLeaderToken, "new-leader-value");
        boolean oldWrite = store.write(oldLeaderToken, "stale-leader-value");
        boolean ok = check("fencingRejectsOldLeader", newWrite && !oldWrite
                        && "new-leader-value".equals(store.value()),
                "newWrite=" + newWrite + " oldWrite=" + oldWrite + " value=" + store.value());
        return ok;
    }

    private static final class FencedStore {
        private final AtomicLong lastSeen = new AtomicLong(0);
        private volatile String value = "";
        boolean write(long token, String newValue) {
            long seen = lastSeen.get();
            if (token <= seen) {
                return false;
            }
            if (!lastSeen.compareAndSet(seen, token)) {
                return false;
            }
            value = newValue;
            return true;
        }
        String value() { return value; }
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}