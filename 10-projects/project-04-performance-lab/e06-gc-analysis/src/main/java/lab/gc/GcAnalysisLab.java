package lab.gc;

import java.util.ArrayList;
import java.util.List;

/**
 * E06：短生命周期对象分配压力，配合不同 GC 参数（G1/ZGC）观察 GC 日志与停顿。
 * 需在 JVM 参数中开启 -Xlog:gc*；不同 GC 的对比由运行脚本收集。
 */
public final class GcAnalysisLab {
    private GcAnalysisLab() { }

    public static void main(String[] args) throws Exception {
        int rounds = 20;
        long sink = 0;
        List<byte[]> survivors = new ArrayList<>();
        for (int i = 0; i < rounds; i++) {
            for (int j = 0; j < 20_000; j++) {
                byte[] block = new byte[1024];
                block[0] = (byte) j;
                sink += block[0];
            }
            if (i % 5 == 0) {
                survivors.add(new byte[256 * 1024]);
            }
        }
        System.out.println("E06 rounds=" + rounds + " sink=" + sink + " survivors=" + survivors.size());
        boolean ok = check("allocationCompleted", sink != 0 && survivors.size() == 4,
                "survivors=" + survivors.size());
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E06");
        System.exit(ok ? 0 : 1);
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}