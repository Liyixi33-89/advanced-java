package lab.cpu;

/**
 * E04：构造可定位的 CPU 热点，用于 JFR / jstack / profiler 观测。
 * 主线程跑 CPU 密集型工作，另外 2 个线程休眠；程序运行约 20 秒供采样。
 */
public final class CpuHotspotLab {
    private CpuHotspotLab() { }

    public static void main(String[] args) throws Exception {
        long end = System.nanoTime() + 20_000_000_000L;
        Thread sleeper1 = new Thread(CpuHotspotLab::sleepLoop, "cpu-sleeper-1");
        Thread sleeper2 = new Thread(CpuHotspotLab::sleepLoop, "cpu-sleeper-2");
        sleeper1.start();
        sleeper2.start();
        long iterations = 0;
        long checksum = 0;
        while (System.nanoTime() < end) {
            checksum += hotHash(iterations++);
        }
        sleeper1.interrupt();
        sleeper2.interrupt();
        sleeper1.join();
        sleeper2.join();
        System.out.println("E04 iterations=" + iterations + " checksum=" + checksum);
        boolean ok = check("hotspotRan", iterations > 0 && checksum != 0,
                "iterations=" + iterations + " checksum=" + checksum);
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E04");
        System.exit(ok ? 0 : 1);
    }

    /** 故意制造的 CPU 热点方法，火焰图应能定位到这里。 */
    private static long hotHash(long x) {
        long v = x * 0x9E3779B97F4A7C15L;
        for (int i = 0; i < 200; i++) {
            v ^= (v << 13);
            v ^= (v >>> 7);
            v ^= (v << 17);
        }
        return v;
    }

    private static void sleepLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}