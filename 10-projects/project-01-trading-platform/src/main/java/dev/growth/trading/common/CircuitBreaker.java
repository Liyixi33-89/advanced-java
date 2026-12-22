package dev.growth.trading.common;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * T-P3 最小熔断器：三态状态机（CLOSED / OPEN / HALF_OPEN）。
 * 通过滑动窗口统计失败率；OPEN 期间快速失败，经过 openTimeoutMillis 后进入 HALF_OPEN
 * 放行有限探测请求；探测成功达到阈值→CLOSED，失败→OPEN。
 */
public class CircuitBreaker {
    public enum State { CLOSED, OPEN, HALF_OPEN }

    private final int windowSize;
    private final int minCalls;
    private final double failureRateThreshold;
    private final long openTimeoutMillis;
    private final int halfOpenMaxCalls;
    private final int halfOpenSuccessThreshold;

    private State state = State.CLOSED;
    private final Deque<Boolean> window = new ArrayDeque<>();
    private int halfOpenCalls;
    private int halfOpenSuccess;
    private int halfOpenFailures;
    private long openedAtMillis;
    private long stateChangedAtMillis;

    public CircuitBreaker(int windowSize, int minCalls, double failureRateThreshold,
                          long openTimeoutMillis, int halfOpenMaxCalls, int halfOpenSuccessThreshold) {
        this.windowSize = windowSize;
        this.minCalls = minCalls;
        this.failureRateThreshold = failureRateThreshold;
        this.openTimeoutMillis = openTimeoutMillis;
        this.halfOpenMaxCalls = halfOpenMaxCalls;
        this.halfOpenSuccessThreshold = halfOpenSuccessThreshold;
        this.stateChangedAtMillis = System.currentTimeMillis();
    }

    public static CircuitBreaker defaults() {
        return new CircuitBreaker(20, 10, 0.5, 5_000, 5, 3);
    }

    public synchronized State state() {
        refreshState();
        return state;
    }

    /** 是否允许本次调用通过（OPEN→拒绝；HALF_OPEN 超探测上限→拒绝）。 */
    public synchronized boolean tryAcquire() {
        refreshState();
        if (state == State.CLOSED) {
            return true;
        }
        if (state == State.OPEN) {
            return false;
        }
        if (halfOpenCalls >= halfOpenMaxCalls) {
            return false;
        }
        halfOpenCalls++;
        return true;
    }

    public synchronized void recordSuccess() {
        refreshState();
        if (state == State.HALF_OPEN) {
            halfOpenSuccess++;
            if (halfOpenSuccess >= halfOpenSuccessThreshold) {
                transition(State.CLOSED);
            }
            return;
        }
        push(true);
        evaluate();
    }

    public synchronized void recordFailure() {
        refreshState();
        if (state == State.HALF_OPEN) {
            halfOpenFailures++;
            transition(State.OPEN);
            return;
        }
        push(false);
        evaluate();
    }

    private void push(boolean success) {
        window.addLast(success);
        while (window.size() > windowSize) {
            window.pollFirst();
        }
    }

    private void evaluate() {
        if (window.size() < minCalls) {
            return;
        }
        long failures = window.stream().filter(v -> !v).count();
        double rate = (double) failures / window.size();
        if (rate >= failureRateThreshold) {
            transition(State.OPEN);
        }
    }

    private void refreshState() {
        long now = System.currentTimeMillis();
        if (state == State.OPEN && now - openedAtMillis >= openTimeoutMillis) {
            transition(State.HALF_OPEN);
        }
    }

    private void transition(State next) {
        state = next;
        stateChangedAtMillis = System.currentTimeMillis();
        if (next == State.OPEN) {
            openedAtMillis = stateChangedAtMillis;
            window.clear();
        } else if (next == State.HALF_OPEN) {
            halfOpenCalls = 0;
            halfOpenSuccess = 0;
            halfOpenFailures = 0;
        } else if (next == State.CLOSED) {
            window.clear();
            halfOpenCalls = 0;
            halfOpenSuccess = 0;
            halfOpenFailures = 0;
        }
    }

    public synchronized long stateChangedAtMillis() {
        return stateChangedAtMillis;
    }

    public synchronized void reset() {
        state = State.CLOSED;
        window.clear();
        halfOpenCalls = 0;
        halfOpenSuccess = 0;
        halfOpenFailures = 0;
        stateChangedAtMillis = System.currentTimeMillis();
        openedAtMillis = 0;
    }

    public synchronized int halfOpenFailures() {
        return halfOpenFailures;
    }
}