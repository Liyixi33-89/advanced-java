package lab.memory;

import java.util.ArrayList;
import java.util.List;

/**
 * E05：可复现的堆内存增长程序，用于 jmap 堆转储与 MAT 引用链分析。
 * 泄漏原因：静态 List 永久持有 byte[]，循环结束后也不释放。
 */
public final class MemoryLeakLab {
    private static final List<byte[]> LEAK = new ArrayList<>();
    private static final int CHUNKS = 64;
    private static final int CHUNK_BYTES = 1024 * 1024;

    private MemoryLeakLab() { }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < CHUNKS; i++) {
            LEAK.add(new byte[CHUNK_BYTES]);
            if (i % 16 == 15) {
                System.out.println("E05 retainedMB=" + (i + 1));
                Thread.sleep(300);
            }
        }
        long used = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        boolean ok = check("retainedChunks", LEAK.size() == CHUNKS && used > 0,
                "chunks=" + LEAK.size() + " usedMB=" + used / (1024 * 1024));
        System.out.println("RESULT " + (ok ? "PASS" : "FAIL") + " E05");
        System.exit(ok ? 0 : 1);
    }

    private static boolean check(String name, boolean condition, String detail) {
        System.out.println("ASSERT " + name + " " + (condition ? "OK" : "FAIL") + " " + detail);
        return condition;
    }
}