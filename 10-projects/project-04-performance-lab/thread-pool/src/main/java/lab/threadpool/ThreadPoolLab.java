package lab.threadpool;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * ThreadPoolExecutor 行为实验室。仅依赖 JDK 标准库，运行参数见同目录 README.md。
 *
 * <p>每个实验用断言 + 退出码判定，不用输出关键词冒充成功。
 * NEG 模式故意写一个错误断言，用于验证验证脚本能检测到失败。
 */
public final class ThreadPoolLab {

    private ThreadPoolLab() {
    }

    public static void main(String[] args) {
        String exp = args.length > 0 ? args[0] : "all";
        boolean ok;
        try {
            ok = switch (exp) {
                case "E1" -> experiment1();
                case "E2" -> experiment2();
                case "E3" -> experiment3();
                case "E4" -> experiment4();
                case "E5" -> experiment5();
                case "NEG" -> negativeSample();
                case "all" -> experiment1() && experiment2() && experiment3() && experiment4() && experiment5();
                default -> {
                    System.err.println("UNKNOWN experiment: " + exp);
                    yield false;
                }
            };
        } catch (Throwable t) {
            System.err.println("EXCEPTION in " + exp + ": " + t);
            t.printStackTrace(System.err);
            ok = false;
        }
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " " + exp);
        System.exit(ok ? 0 : 1);
    }

    /** E1：core 未满时，任务直接创建新工作线程。 */
    private static boolean experiment1() {
        System.out.println("== E1 core 线程按需创建 ==");
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(3);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2, 4, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(10), factory("e1"), countingReject(rejected));

        boolean run = submitBlocked(pool, 3, gate, started);
        // core=2 时第 3 个任务留在队列中，不会执行，因此 started 只减到 1。
        run &= waitUntil(started::getCount, count -> count == 1, 3000);
        int poolSize = pool.getPoolSize();
        int queued = pool.getQueue().size();
        System.out.println("E1 observed poolSize=" + poolSize + " queue=" + queued
                + " started=" + started.getCount() + " rejected=" + rejected.get());

        boolean ok = check("E1", run && poolSize == 2 && queued == 1 && rejected.get() == 0,
                "expect poolSize=2 queue=1 rejected=0");
        return shutdown(pool, gate) && ok;
    }

    /** E2：core 满后先入队；队列满且 pool<max 时才创建非 core 线程。 */
    private static boolean experiment2() {
        System.out.println("== E2 队列优先于扩容 ==");
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(5);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2, 4, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(2), factory("e2"), countingReject(rejected));

        boolean run = submitBlocked(pool, 4, gate, started);
        // 前 4 个任务里只有 2 个进入工作线程，另外 2 个在队列中等待。
        run &= waitUntil(started::getCount, count -> count == 3, 3000);
        int poolSizeAfter4 = pool.getPoolSize();
        int queueAfter4 = pool.getQueue().size();
        System.out.println("E2 after4 poolSize=" + poolSizeAfter4 + " queue=" + queueAfter4);

        run &= submitBlocked(pool, 1, gate, started);
        // 第 5 个任务因队列满而触发第 3 个工作线程，started 从 3 减到 2。
        run &= waitUntil(started::getCount, count -> count == 2, 3000);
        int poolSizeAfter5 = pool.getPoolSize();
        int queueAfter5 = pool.getQueue().size();
        System.out.println("E2 after5 poolSize=" + poolSizeAfter5 + " queue=" + queueAfter5);

        boolean ok = check("E2", run && poolSizeAfter4 == 2 && queueAfter4 == 2
                        && poolSizeAfter5 == 3 && queueAfter5 == 2 && rejected.get() == 0,
                "expect after4(2,2) after5(3,2)");
        return shutdown(pool, gate) && ok;
    }

    /** E3：队列满且达到 max 时触发拒绝策略。 */
    private static boolean experiment3() {
        System.out.println("== E3 拒绝策略触发 ==");
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(3);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1, 2, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(1), factory("e3"), countingReject(rejected));

        boolean run = submitBlocked(pool, 3, gate, started);
        // core=1 且队列容量 1：只有第 1、3 个任务进入线程，started 减到 1。
        run &= waitUntil(started::getCount, count -> count == 1, 3000);
        pool.execute(() -> {
        });
        int rejects = rejected.get();
        System.out.println("E3 rejected=" + rejects + " poolSize=" + pool.getPoolSize()
                + " queue=" + pool.getQueue().size());

        boolean ok = check("E3", run && rejects == 1 && pool.getPoolSize() == 2
                        && pool.getQueue().size() == 1,
                "expect rejected=1 poolSize=2 queue=1");
        return shutdown(pool, gate) && ok;
    }

    /** E4：非 core 线程空闲超过 keepAlive 后被回收。 */
    private static boolean experiment4() {
        System.out.println("== E4 非 core 线程回收 ==");
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(2);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1, 2, 300, TimeUnit.MILLISECONDS,
                new SynchronousQueue<>(), factory("e4"), countingReject(rejected));
        pool.allowCoreThreadTimeOut(false);

        boolean run = submitBlocked(pool, 2, gate, started);
        run &= waitUntil(started::getCount, count -> count == 0, 3000);
        int peak = pool.getPoolSize();
        gate.countDown();
        run &= waitUntil(pool::getPoolSize, size -> size == 1, 3000);
        int after = pool.getPoolSize();
        System.out.println("E4 peak=" + peak + " after=" + after);

        boolean ok = check("E4", run && peak == 2 && after == 1 && rejected.get() == 0,
                "expect peak=2 after=1");
        return shutdown(pool, new CountDownLatch(0)) && ok;
    }

    /** E5：execute() 的任务异常可从 afterExecute 观察到，且工作线程会被替换。 */
    private static boolean experiment5() {
        System.out.println("== E5 任务异常与线程替换 ==");
        AtomicReference<Throwable> observed = new AtomicReference<>();
        AtomicReference<Thread> failedWorker = new AtomicReference<>();
        AtomicReference<Thread> replacementWorker = new AtomicReference<>();
        AtomicInteger completed = new AtomicInteger();
        CountDownLatch afterLatch = new CountDownLatch(1);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1, 1, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(10), factory("e5")) {
            @Override
            protected void afterExecute(Runnable r, Throwable t) {
                if (t != null) {
                    observed.set(t);
                    afterLatch.countDown();
                }
            }
        };

        pool.execute(() -> {
            failedWorker.set(Thread.currentThread());
            throw new IllegalStateException("lab-exception");
        });
        boolean run = waitUntil(afterLatch::getCount, count -> count == 0, 3000);
        Throwable seen = observed.get();
        pool.execute(() -> {
            replacementWorker.set(Thread.currentThread());
            completed.incrementAndGet();
        });
        run &= waitUntil(completed::get, value -> value == 1, 3000);
        run &= waitUntil(pool::getCompletedTaskCount, value -> value == 2, 3000);
        int completedTasks = (int) pool.getCompletedTaskCount();
        boolean replaced = failedWorker.get() != null && replacementWorker.get() != null
                && failedWorker.get() != replacementWorker.get();
        System.out.println("E5 observed=" + (seen == null ? "null" : seen.getClass().getSimpleName())
                + " completedTasks=" + completedTasks + " poolSize=" + pool.getPoolSize()
                + " replaced=" + replaced);

        boolean ok = check("E5", run && seen instanceof IllegalStateException
                        && completedTasks == 2 && pool.getPoolSize() == 1 && replaced,
                "expect observed=IllegalStateException completedTasks=2 poolSize=1 replaced=true");
        return shutdown(pool, new CountDownLatch(0)) && ok;
    }

    /** 负样本：故意写错断言，验证验证脚本遇到失败会非零退出。 */
    private static boolean negativeSample() {
        System.out.println("== NEG 负样本（故意失败） ==");
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1, 1, 60, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(1), factory("neg"));
        boolean ok = check("NEG", pool.getCorePoolSize() == 99,
                "expect corePoolSize=99（实际应为 1，本实验必须失败）");
        shutdown(pool, new CountDownLatch(0));
        return ok;
    }

    private static boolean submitBlocked(ThreadPoolExecutor pool, int count,
                                         CountDownLatch gate, CountDownLatch started) {
        try {
            for (int i = 0; i < count; i++) {
                pool.execute(() -> {
                    started.countDown();
                    try {
                        gate.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            return true;
        } catch (RuntimeException e) {
            System.err.println("SUBMIT FAILED: " + e);
            return false;
        }
    }

    private static boolean shutdown(ThreadPoolExecutor pool, CountDownLatch gate) {
        gate.countDown();
        pool.shutdown();
        try {
            if (!pool.awaitTermination(5, TimeUnit.SECONDS)) {
                pool.shutdownNow();
                return false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pool.shutdownNow();
            return false;
        }
        return true;
    }

    private static RejectedExecutionHandler countingReject(AtomicInteger counter) {
        return (r, executor) -> {
            counter.incrementAndGet();
            System.out.println("REJECTED task=" + r);
        };
    }

    private static ThreadFactory factory(String prefix) {
        AtomicInteger n = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + n.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        };
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }

    private static boolean waitUntil(LongSupplier supplier,
                                     java.util.function.LongPredicate done, long timeoutMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (done.test(supplier.getAsLong())) {
                return true;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return done.test(supplier.getAsLong());
    }
}
