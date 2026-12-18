package lab.jmm;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * E02：JMM 可见性与竞态最小实验。断言的是确定性竞态行为，不伪造 JIT 不可见性复现。
 */
public final class JmmLab {
    private static volatile boolean stopFlag;

    private JmmLab() { }

    public static void main(String[] args) throws Exception {
        boolean ok = raceCheckThenAct() && volatileStopFlag() && atomicCounter();
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E02");
        System.exit(ok ? 0 : 1);
    }

    /** 两个线程都读到 0 后各自写 1，确定性丢失一次更新（非原子读改写）。 */
    private static boolean raceCheckThenAct() throws Exception {
        int[] shared = {0};
        CountDownLatch bothRead = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Runnable task = () -> {
            int seen = shared[0];
            bothRead.countDown();
            try {
                go.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            shared[0] = seen + 1;
        };
        Thread a = new Thread(task, "jmm-a");
        Thread b = new Thread(task, "jmm-b");
        a.start();
        b.start();
        bothRead.await(2, TimeUnit.SECONDS);
        go.countDown();
        a.join(2000);
        b.join(2000);
        boolean ok = check("raceCheckThenAct", shared[0] == 1, "final=" + shared[0] + " expected=1 (lost update)");
        return ok;
    }

    /** volatile 写对另一线程的停止标志可见；用等待证明，不声称已复现非 volatile 失败。 */
    private static boolean volatileStopFlag() throws Exception {
        AtomicBoolean stop = new AtomicBoolean(false);
        stopFlag = false;
        Thread worker = new Thread(() -> {
            while (!stopFlag) {
                Thread.onSpinWait();
            }
            stop.set(true);
        }, "jmm-volatile-worker");
        worker.start();
        Thread.sleep(100);
        stopFlag = true;
        worker.join(2000);
        boolean ok = check("volatileStopFlag", stop.get() && !worker.isAlive(),
                "workerStopped=" + stop.get());
        return ok;
    }

    /** 多个线程自增普通变量会丢更新；AtomicInteger 修复计数。 */
    private static boolean atomicCounter() throws Exception {
        int threads = 8;
        int perThread = 20000;
        int[] unsafe = {0};
        AtomicInteger safe = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                for (int j = 0; j < perThread; j++) {
                    unsafe[0]++;
                    safe.incrementAndGet();
                }
                done.countDown();
            }).start();
        }
        done.await(5, TimeUnit.SECONDS);
        int expected = threads * perThread;
        boolean ok = check("atomicCounter", unsafe[0] < expected && safe.get() == expected,
                "unsafe=" + unsafe[0] + " atomic=" + safe.get() + " expected=" + expected);
        return ok;
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}