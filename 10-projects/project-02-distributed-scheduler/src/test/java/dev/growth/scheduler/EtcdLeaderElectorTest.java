package dev.growth.scheduler;

import dev.growth.scheduler.coordination.EtcdLeaderElector;
import dev.growth.scheduler.coordination.FenceStore;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S-P1 真实 etcd（v3.5.17，本机 127.0.0.1:2379）Leader 选举与 fencing 测试。
 * etcd 不可达时跳过（Assumptions），不伪装通过。
 */
@SpringBootTest
@ActiveProfiles("test")
class EtcdLeaderElectorTest {
    @Autowired private EtcdLeaderElector elector;
    @Autowired private FenceStore fenceStore;

    @Test
    void campaignElectsSingleLeaderAndKeepAliveWorks() {
        Assumptions.assumeTrue(etcdAvailable(), "etcd not reachable on " + elector.endpoints());
        elector.resign();
        // 清理可能残留的 leader key：让租约过期（测试配置 ttl=2s）
        try { Thread.sleep(2500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        long tokenA = elector.campaign("node-A");
        assertTrue(tokenA > 0, "node-A should become leader");
        assertEquals("node-A", elector.currentLeader());

        EtcdLeaderElector second = new EtcdLeaderElector(elector.endpoints(), "/scheduler/test/leader", 2);
        long tokenB = second.campaign("node-B");
        assertEquals(0, tokenB, "node-B must not become leader while node-A holds lease");

        assertTrue(elector.keepAlive(), "leader keeps lease alive");
        assertTrue(elector.isLeader("node-A"));
        elector.resign();
        assertFalse(elector.isLeader("node-A"));
    }

    @Test
    void fenceTokenMonotonicAcrossLeaderChange() {
        Assumptions.assumeTrue(etcdAvailable(), "etcd not reachable on " + elector.endpoints());
        elector.resign();
        try { Thread.sleep(2500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        fenceStore.clearAll();
        long firstToken = elector.campaign("node-A");
        assertTrue(firstToken > 0);
        // 模拟新任期获得更大 fenceToken
        long secondToken = firstToken + 1;
        assertTrue(fenceStore.acquire("res", secondToken, "node-B"));
        // 旧任期 token 被存储拒绝
        assertFalse(fenceStore.acquire("res", firstToken, "node-A"), "old fence token must be rejected");
        assertEquals(secondToken, fenceStore.currentToken("res"));
        elector.resign();
    }

    private boolean etcdAvailable() {
        try {
            java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder(
                            java.net.URI.create(elector.endpoints() + "/health"))
                    .timeout(java.time.Duration.ofSeconds(2)).GET().build();
            return client.send(req, java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }
}