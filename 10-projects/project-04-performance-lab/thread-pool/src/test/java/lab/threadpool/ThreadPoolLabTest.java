package lab.threadpool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * ThreadPoolExecutor 行为 JUnit 测试。
 * 这些是单机机制测试，不是容量压测或生产可用性证明。
 */
@Timeout(10)
class ThreadPoolLabTest {
    private final List<ThreadPoolExecutor> pools = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (ThreadPoolExecutor pool : pools) {
            if (!pool.isShutdown()) {
                pool.shutdownNow();
            }
        }
    }

    private ThreadPoolExecutor register(ThreadPoolExecutor pool) {
        pools.add(pool);
        return pool;
    }

    @Test
    void coreThreadsCreatedOnDemandThenQueuedBeforeExpansion() throws Exception {
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(3);
        ThreadPoolExecutor pool = register(new ThreadPoolExecutor(
                2, 4, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(10),
                r -> new Thread(r, "junit-core"),
                (r, e) -> rejected.incrementAndGet()));
        assertTrue(submitBlocked(pool, 3, gate, started));
        assertTrue(waitUntil(() -> started.getCount() == 1));
        assertEquals(2, pool.getPoolSize());
        assertEquals(1, pool.getQueue().size());
        assertEquals(0, rejected.get());
        gate.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
    }

    @Test
    void queueIsFilledBeforeNonCoreExpansion() throws Exception {
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(5);
        ThreadPoolExecutor pool = register(new ThreadPoolExecutor(
                2, 4, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(2),
                r -> new Thread(r, "junit-queue"),
                (r, e) -> rejected.incrementAndGet()));
        assertTrue(submitBlocked(pool, 4, gate, started));
        assertTrue(waitUntil(() -> started.getCount() == 3));
        assertEquals(2, pool.getPoolSize());
        assertEquals(2, pool.getQueue().size());
        assertTrue(submitBlocked(pool, 1, gate, started));
        assertTrue(waitUntil(() -> started.getCount() == 2));
        assertEquals(3, pool.getPoolSize());
        assertEquals(2, pool.getQueue().size());
        assertEquals(0, rejected.get());
        gate.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
    }

    @Test
    void rejectsWhenQueueFullAndMaximumReached() throws Exception {
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(3);
        ThreadPoolExecutor pool = register(new ThreadPoolExecutor(
                1, 2, 60, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(1),
                r -> new Thread(r, "junit-reject"),
                (r, e) -> rejected.incrementAndGet()));
        assertTrue(submitBlocked(pool, 3, gate, started));
        assertTrue(waitUntil(() -> started.getCount() == 1));
        pool.execute(() -> { });
        assertEquals(1, rejected.get());
        assertEquals(2, pool.getPoolSize());
        assertEquals(1, pool.getQueue().size());
        gate.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
    }

    @Test
    void abortPolicyThrowsRejectedExecutionException() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        ThreadPoolExecutor pool = register(new ThreadPoolExecutor(
                1, 1, 60, TimeUnit.SECONDS,
                new SynchronousQueue<>()));
        pool.execute(() -> {
            started.countDown();
            awaitQuietly(gate);
        });
        assertTrue(started.await(2, TimeUnit.SECONDS));
        assertThrows(RejectedExecutionException.class, () -> pool.execute(() -> { }));
        gate.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
    }

    @Test
    void nonCoreThreadTimesOutWhileCoreStays() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(2);
        ThreadPoolExecutor pool = register(new ThreadPoolExecutor(
                1, 2, 250, TimeUnit.MILLISECONDS,
                new SynchronousQueue<>(),
                r -> new Thread(r, "junit-recycle")));
        assertTrue(submitBlocked(pool, 2, gate, started));
        assertTrue(waitUntil(() -> started.getCount() == 0));
        assertEquals(2, pool.getPoolSize());
        gate.countDown();
        assertTrue(waitUntil(() -> pool.getPoolSize() == 1));
        assertFalse(pool.allowsCoreThreadTimeOut());
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
    }

    @Test
    void exceptionFromExecuteIsVisibleAndWorkerIsReplaced() throws Exception {
        AtomicReference<Throwable> observed = new AtomicReference<>();
        AtomicReference<Thread> failed = new AtomicReference<>();
        AtomicReference<Thread> replacement = new AtomicReference<>();
        CountDownLatch afterLatch = new CountDownLatch(1);
        AtomicInteger completed = new AtomicInteger();
        ThreadPoolExecutor pool = register(new ThreadPoolExecutor(
                1, 1, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(10),
                r -> new Thread(r, "junit-exception")) {
            @Override
            protected void afterExecute(Runnable r, Throwable t) {
                if (t != null) {
                    observed.set(t);
                    afterLatch.countDown();
                }
            }
        });
        pool.execute(() -> {
            failed.set(Thread.currentThread());
            throw new IllegalStateException("junit-exception");
        });
        assertTrue(afterLatch.await(2, TimeUnit.SECONDS));
        assertNotNull(observed.get());
        pool.execute(() -> {
            replacement.set(Thread.currentThread());
            completed.incrementAndGet();
        });
        assertTrue(waitUntil(() -> completed.get() == 1));
        assertEquals(2, pool.getCompletedTaskCount());
        assertNotNull(failed.get());
        assertNotSame(failed.get(), replacement.get());
        assertEquals(1, pool.getPoolSize());
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
    }

    @Test
    void concurrentDuplicateSuppressionContractIsDemonstratedWithAtomicGate() throws Exception {
        // 说明：线程池本身不提供幂等，业务需要自己的去重；这里验证并发计数竞争场景的基础。
        AtomicInteger counter = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(32);
        ThreadPoolExecutor pool = register(new ThreadPoolExecutor(
                8, 8, 60, TimeUnit.SECONDS, new LinkedBlockingQueue<>(64),
                r -> new Thread(r, "junit-concurrent")));
        for (int i = 0; i < 32; i++) {
            pool.execute(() -> {
                awaitQuietly(start);
                counter.incrementAndGet();
                done.countDown();
            });
        }
        start.countDown();
        assertTrue(done.await(3, TimeUnit.SECONDS));
        assertEquals(32, counter.get());
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
    }

    private static boolean submitBlocked(ThreadPoolExecutor pool, int count,
                                         CountDownLatch gate, CountDownLatch started) {
        for (int i = 0; i < count; i++) {
            pool.execute(() -> {
                started.countDown();
                awaitQuietly(gate);
            });
        }
        return true;
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10);
        }
        return condition.getAsBoolean();
    }
}