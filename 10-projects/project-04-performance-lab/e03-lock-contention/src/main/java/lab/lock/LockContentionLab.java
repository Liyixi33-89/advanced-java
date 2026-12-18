package lab.lock;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * E03：无锁 CAS、synchronized、ReentrantLock 竞争下的吞吐对比。
 * 结果是本机微基准，不当作生产容量；不做“谁绝对更快”的断言。
 */
public final class LockContentionLab {
    private static final int THREADS = 4;
    private static final int ITERATIONS = 100_000;

    private LockContentionLab() { }

    public static void main(String[] args) throws Exception {
        long atomicNs = runAtomic();
        long syncNs = runSynchronized();
        long lockNs = runReentrantLock();
        System.out.printf("E03 atomicMs=%.1f syncMs=%.1f lockMs=%.1f threads=%d ops=%d%n",
                atomicNs / 1e6, syncNs / 1e6, lockNs / 1e6, THREADS, THREADS * ITERATIONS);
        boolean ok = check("allMethodsPositive", atomicNs > 0 && syncNs > 0 && lockNs > 0,
                "all counters completed");
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E03");
        System.exit(ok ? 0 : 1);
    }

    private static long runAtomic() throws Exception {
        AtomicLong counter = new AtomicLong();
        return run(() -> counter.incrementAndGet(), () -> check("atomicCount", counter.get() == THREADS * ITERATIONS,
                "count=" + counter.get()));
    }

    private static long runSynchronized() throws Exception {
        long[] counter = {0};
        return run(() -> {
            synchronized (counter) {
                counter[0]++;
            }
        }, () -> check("synchronizedCount", counter[0] == THREADS * ITERATIONS, "count=" + counter[0]));
    }

    private static long runReentrantLock() throws Exception {
        ReentrantLock lock = new ReentrantLock();
        long[] counter = {0};
        return run(() -> {
            lock.lock();
            try {
                counter[0]++;
            } finally {
                lock.unlock();
            }
        }, () -> check("reentrantLockCount", counter[0] == THREADS * ITERATIONS, "count=" + counter[0]));
    }

    private static long run(Runnable work, Runnable verify) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);
        Thread[] threads = new Thread[THREADS];
        for (int i = 0; i < THREADS; i++) {
            threads[i] = new Thread(() -> {
                try {
                    start.await();
                    for (int j = 0; j < ITERATIONS; j++) {
                        work.run();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        for (Thread t : threads) t.start();
        long startNs = System.nanoTime();
        start.countDown();
        done.await(30, TimeUnit.SECONDS);
        long elapsed = System.nanoTime() - startNs;
        for (Thread t : threads) t.join(2000);
        verify.run();
        return elapsed;
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}