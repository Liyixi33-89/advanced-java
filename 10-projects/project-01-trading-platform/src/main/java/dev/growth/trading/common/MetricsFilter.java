package dev.growth.trading.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * T-P3 请求级指标：按「方法 + 路径模板」统计请求数、失败数（HTTP >= 400）与延迟分桶。
 * 路径用原始 URI 前缀粗粒度归一，避免高基数标签。
 */
@Component
@Order(2)
public class MetricsFilter extends OncePerRequestFilter {
    private final MetricsRegistry metrics;

    public MetricsFilter(MetricsRegistry metrics) {
        this.metrics = metrics;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        String key = request.getMethod() + " " + normalize(request.getRequestURI());
        try {
            chain.doFilter(request, response);
        } finally {
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            metrics.inc("http.requests.total");
            metrics.observeLatency(key, elapsedMs);
            if (response.getStatus() >= 400) {
                metrics.inc("http.requests.failed");
                metrics.inc(key + ".failed");
            }
        }
    }

    private String normalize(String uri) {
        String[] parts = uri.split("/");
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < parts.length; i++) {
            String p = parts[i];
            if (p.isEmpty()) {
                continue;
            }
            out.append('/');
            if (p.length() >= 16 || p.chars().allMatch(Character::isDigit)) {
                out.append("{id}");
            } else {
                out.append(p);
            }
        }
        return out.length() == 0 ? "/" : out.toString();
    }
}