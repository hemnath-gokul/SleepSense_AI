package com.sleepsense.common.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import com.sleepsense.common.config.AppProperties;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Small in-memory token-bucket limiter for the abuse-prone legacy routes:
 * registration, login, and multipart upload.
 *
 * <p>The map is capped to avoid unbounded growth from spoofed clients; when the
 * cap is reached it is cleared, which resets budgets rather than leaking memory.
 * A distributed deployment would swap this for Redis-backed buckets.</p>
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final int MAX_TRACKED_CLIENTS = 10_000;
    private static final int TOO_MANY_REQUESTS = 429;

    private final AppProperties properties;
    private final ConcurrentMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public RateLimitFilter(AppProperties properties) {
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String route = bucketRoute(request);
        if (route == null) {
            filterChain.doFilter(request, response);
            return;
        }

        int capacity = "upload".equals(route)
                ? properties.rateLimit().uploadCapacity()
                : properties.rateLimit().authCapacity();
        if (capacity <= 0) {
            filterChain.doFilter(request, response);
            return;
        }

        String key = route + ":" + clientAddress(request);
        if (buckets.size() >= MAX_TRACKED_CLIENTS) {
            buckets.clear();
        }
        Bucket bucket = buckets.computeIfAbsent(key, ignored -> newBucket(capacity));
        if (bucket.tryConsume(1)) {
            filterChain.doFilter(request, response);
            return;
        }

        response.setStatus(TOO_MANY_REQUESTS);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json");
        response.setHeader("Retry-After", "60");
        response.getWriter().write("{\"message\":\"Too many requests. Please try again later.\"}");
    }

    private Bucket newBucket(int capacity) {
        Duration refillPeriod = Duration.ofMinutes(Math.max(1, properties.rateLimit().authRefillMinutes()));
        return Bucket.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(capacity)
                        .refillGreedy(capacity, refillPeriod)
                        .build())
                .build();
    }

    private static String bucketRoute(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return null;
        }
        return switch (request.getRequestURI()) {
            case "/user/register", "/user/login", "/api/v1/auth/token" -> "auth";
            case "/upload", "/api/v1/analyses",
                 "/user/getUser", "/files/create", "/files/delete" -> "upload";
            default -> null;
        };
    }

    private String clientAddress(HttpServletRequest request) {
        if (properties.rateLimit().trustProxy()) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",", 2)[0].trim();
            }
        }
        return request.getRemoteAddr();
    }
}
