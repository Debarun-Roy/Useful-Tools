package common.filter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CorsFilterTest {
    private static final String STAGING_ORIGIN = "https://usefultools-deba.vercel.app";

    @Test
    void allowsOnlyConfiguredStagingOriginAndCredentialedApiPreflight() throws Exception {
        CorsFilter filter = new CorsFilter(Set.of(STAGING_ORIGIN));
        Map<String, String> headers = new HashMap<>();
        AtomicInteger status = new AtomicInteger();
        AtomicInteger chainCalls = new AtomicInteger();
        filter.doFilter(request("OPTIONS", STAGING_ORIGIN), response(headers, status),
                (request, response) -> chainCalls.incrementAndGet());

        assertEquals(HttpServletResponse.SC_OK, status.get());
        assertEquals(STAGING_ORIGIN, headers.get("Access-Control-Allow-Origin"));
        assertEquals("true", headers.get("Access-Control-Allow-Credentials"));
        assertTrue(headers.get("Access-Control-Allow-Methods").contains("GET"));
        assertTrue(headers.get("Access-Control-Allow-Methods").contains("POST"));
        assertTrue(headers.get("Access-Control-Allow-Headers").contains("X-XSRF-TOKEN"));
        assertEquals("Origin", headers.get("Vary"));
        assertEquals(0, chainCalls.get(), "Preflight is answered before authenticated filters");
    }

    @Test
    void doesNotReflectAnUnconfiguredOrigin() throws Exception {
        CorsFilter filter = new CorsFilter(Set.of(STAGING_ORIGIN));
        Map<String, String> headers = new HashMap<>();
        AtomicInteger chainCalls = new AtomicInteger();
        filter.doFilter(request("GET", "https://untrusted.example"), response(headers, new AtomicInteger()),
                (request, response) -> chainCalls.incrementAndGet());

        assertFalse(headers.containsKey("Access-Control-Allow-Origin"));
        assertFalse(headers.containsKey("Access-Control-Allow-Credentials"));
        assertEquals("Origin", headers.get("Vary"));
        assertEquals(1, chainCalls.get());
    }

    private static HttpServletRequest request(String method, String origin) {
        return (HttpServletRequest) Proxy.newProxyInstance(CorsFilterTest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (proxy, called, args) -> switch (called.getName()) {
                    case "getMethod" -> method;
                    case "getHeader" -> "Origin".equals(args[0]) ? origin : null;
                    default -> null;
                });
    }

    private static HttpServletResponse response(Map<String, String> headers, AtomicInteger status) {
        return (HttpServletResponse) Proxy.newProxyInstance(CorsFilterTest.class.getClassLoader(),
                new Class<?>[]{HttpServletResponse.class}, (proxy, called, args) -> switch (called.getName()) {
                    case "setHeader", "addHeader" -> { headers.put((String) args[0], (String) args[1]); yield null; }
                    case "setStatus" -> { status.set((int) args[0]); yield null; }
                    default -> null;
                });
    }
}
