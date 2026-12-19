package com.sleepsense.common.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sleepsense.common.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RateLimitFilterTest {

    @Test
    void limitsRepeatedLoginAttempts() throws Exception {
        RateLimitFilter filter = filter(2, 1);

        assertTrue(call(filter, "POST", "/user/login", "10.0.0.1"));
        assertTrue(call(filter, "POST", "/user/login", "10.0.0.1"));

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/user/login", "10.0.0.1"), response, new MockFilterChain());

        assertEquals(429, response.getStatus());
        assertEquals("60", response.getHeader("Retry-After"));
        assertTrue(response.getContentAsString().contains("Too many requests"));
    }

    @Test
    void isolatesBucketsPerClient() throws Exception {
        RateLimitFilter filter = filter(1, 1);

        assertTrue(call(filter, "POST", "/user/login", "10.0.0.1"));
        assertTrue(call(filter, "POST", "/user/login", "10.0.0.2"));
    }

    @Test
    void uploadsUseTheirOwnBudget() throws Exception {
        RateLimitFilter filter = filter(10, 1);

        assertTrue(call(filter, "POST", "/upload", "10.0.0.1"));

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/upload", "10.0.0.1"), response, new MockFilterChain());

        assertEquals(429, response.getStatus());
    }

    @Test
    void nonPostRequestsAreNotLimited() throws Exception {
        RateLimitFilter filter = filter(1, 1);

        assertTrue(call(filter, "GET", "/user/login", "10.0.0.1"));
        assertTrue(call(filter, "GET", "/user/login", "10.0.0.1"));
    }

    @Test
    void disabledCapacityBypassesLimiter() throws Exception {
        RateLimitFilter filter = filter(0, 0);

        assertTrue(call(filter, "POST", "/user/login", "10.0.0.1"));
        assertTrue(call(filter, "POST", "/user/login", "10.0.0.1"));
    }

    private static boolean call(RateLimitFilter filter, String method, String uri, String remoteAddress)
            throws Exception {
        MockHttpServletRequest request = request(method, uri, remoteAddress);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        if (response.getStatus() == 429) {
            assertNull(chain.getRequest());
            return false;
        }
        assertNotNull(chain.getRequest());
        return true;
    }

    private static MockHttpServletRequest request(String method, String uri, String remoteAddress) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRemoteAddr(remoteAddress);
        return request;
    }

    private static RateLimitFilter filter(int authCapacity, int uploadCapacity) {
        AppProperties properties = new AppProperties(
                new AppProperties.Cors("*"),
                new AppProperties.Uploads("uploads"),
                new AppProperties.Security("", false),
                new AppProperties.RateLimit(authCapacity, 1, uploadCapacity));
        return new RateLimitFilter(properties);
    }
}
