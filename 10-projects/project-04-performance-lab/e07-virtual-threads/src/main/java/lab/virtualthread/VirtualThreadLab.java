package lab.virtualthread;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * E07：虚拟线程与固定平台线程池在阻塞任务上的资源边界对比。
 */
public final class VirtualThreadLab {
    private static final int TASKS = 1000;
    private static final int PLATFORM_THREADS = 100;
    private static final long SLEEP_MS = 200;

    private VirtualThreadLab() { }

    public static void main(String[] args) throws Exception {
        long virtualMs = runVirtual();
        long platformMs = runPlatform();
        System.out.printf("E07 virtualMs=%d platformMs=%d tasks=%d platformThreads=%d sleepMs=%d%n",
                virtualMs, platformMs, TASKS, PLATFORM_THREADS, SLEEP_MS);
        boolean ok = check("virtualFasterForBlocking", virtualMs < 3000 && virtualMs < platformMs,
                "virtual=" + virtualMs + "ms platform=" + platformMs + "ms");
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E07");
        System.exit(ok ? 0 : 1);
    }

    private static long runVirtual() throws Exception {
        CountDownLatch done = new CountDownLatch(TASKS);
        long start = System.nanoTime();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < TASKS; i++) {
                executor.submit(() -> {
                    try {
                        Thread.sleep(SLEEP_MS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            if (!done.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("virtual threads timeout");
            }
        }
        return (System.nanoTime() - start) / 1_000_000;
    }

    private static long runPlatform() throws Exception {
        CountDownLatch done = new CountDownLatch(TASKS);
        long start = System.nanoTime();
        var executor = Executors.newFixedThreadPool(PLATFORM_THREADS);
        try {
            for (int i = 0; i < TASKS; i++) {
                executor.submit(() -> {
                    try {
                        Thread.sleep(SLEEP_MS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            if (!done.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("platform threads timeout");
            }
        } finally {
            executor.shutdownNow();
        }
        return (System.nanoTime() - start) / 1_000_000;
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}