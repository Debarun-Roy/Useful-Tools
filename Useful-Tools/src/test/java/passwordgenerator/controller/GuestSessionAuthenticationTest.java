package passwordgenerator.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import common.UserContext;
import common.filter.AuthFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class GuestSessionAuthenticationTest {
    @Test
    void guestLoginCreatesOneReusableGuestSessionRecognizedByAuthFilter() throws Exception {
        Map<String, Object> sessionValues = new HashMap<>();
        HttpSession session = session(sessionValues);
        StringWriter body = new StringWriter();
        List<Cookie> applicationCookies = new ArrayList<>();
        AtomicInteger status = new AtomicInteger();
        HttpServletRequest loginRequest = request("/api/auth/login-guest", session, true, new HashMap<>());
        HttpServletResponse loginResponse = response(body, applicationCookies, status);

        new TestGuestLoginController().post(loginRequest, loginResponse);

        assertEquals(HttpServletResponse.SC_OK, status.get());
        assertEquals("Guest User", sessionValues.get("username"));
        assertEquals("guest", sessionValues.get("role"));
        assertNotNull(sessionValues.get("csrfToken"));
        assertTrue(body.toString().contains("\"username\":\"Guest User\""));
        assertTrue(body.toString().contains("\"role\":\"guest\""));
        assertEquals(1, applicationCookies.size());
        assertEquals("XSRF-TOKEN", applicationCookies.get(0).getName());
        assertFalse(applicationCookies.stream().anyMatch(cookie -> "JSESSIONID".equals(cookie.getName())),
                "The servlet must leave JSESSIONID issuance to Tomcat");

        AuthFilter filter = new AuthFilter();
        AtomicInteger passed = new AtomicInteger();
        for (int requestNumber = 0; requestNumber < 2; requestNumber++) {
            Map<String, Object> requestAttributes = new HashMap<>();
            HttpServletRequest protectedRequest = request("/api/tools/status", session, false, requestAttributes);
            HttpServletResponse protectedResponse = response(new StringWriter(), new ArrayList<>(), new AtomicInteger());
            FilterChain chain = (req, res) -> {
                passed.incrementAndGet();
                assertEquals("Guest User", req.getAttribute("username"));
                assertEquals("guest", req.getAttribute("role"));
                assertEquals("Guest User", UserContext.get());
                assertEquals("guest", UserContext.getRole());
            };
            filter.doFilter(protectedRequest, protectedResponse, chain);
            assertNull(UserContext.get());
            assertNull(UserContext.getRole());
        }
        assertEquals(2, passed.get(), "Repeated requests using the same HttpSession must remain authenticated");
    }

    @Test
    void missingSessionIsRejectedWithoutCreatingOne() throws Exception {
        AtomicInteger status = new AtomicInteger();
        AtomicInteger sessionLookups = new AtomicInteger();
        HttpServletRequest request = (HttpServletRequest) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{HttpServletRequest.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getServletPath" -> "/api/tools/status";
                    case "getSession" -> { sessionLookups.incrementAndGet(); yield null; }
                    default -> null;
                });
        HttpServletResponse response = response(new StringWriter(), new ArrayList<>(), status);

        new AuthFilter().doFilter(request, response, (req, res) -> { throw new AssertionError("unauthenticated chain ran"); });

        assertEquals(1, sessionLookups.get());
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, status.get());
    }

    @Test
    void sessionStatusReturnsIdentityWithoutExposingSessionIdentifier() throws Exception {
        Map<String, Object> values = new HashMap<>();
        values.put("username", "Guest User");
        values.put("role", "guest");
        StringWriter body = new StringWriter();
        AtomicInteger status = new AtomicInteger();
        new SessionStatusController().doGet(
                request("/api/auth/session-status", session(values), false, new HashMap<>()),
                response(body, new ArrayList<>(), status));

        assertEquals(HttpServletResponse.SC_OK, status.get());
        assertTrue(body.toString().contains("\"role\":\"guest\""));
        assertFalse(body.toString().contains("sessionId"));
    }

    @Test
    void sessionStatusTellsSignedOutVisitorsSoWithoutAnError() throws Exception {
        for (HttpSession current : new HttpSession[] {null, session(new HashMap<>())}) {
            StringWriter body = new StringWriter();
            AtomicInteger status = new AtomicInteger();
            AtomicInteger reached = new AtomicInteger();
            HttpServletRequest statusRequest = request("/api/auth/session-status", current, false, new HashMap<>());
            new AuthFilter().doFilter(statusRequest, response(body, new ArrayList<>(), status), (req, res) -> {
                reached.incrementAndGet();
                new SessionStatusController().doGet((HttpServletRequest) req, (HttpServletResponse) res);
            });

            assertEquals(1, reached.get());
            assertEquals(HttpServletResponse.SC_OK, status.get());
            assertTrue(body.toString().contains("\"authenticated\":false"));
            assertFalse(body.toString().contains("username"));
        }
    }

    private static HttpSession session(Map<String, Object> values) {
        return (HttpSession) Proxy.newProxyInstance(GuestSessionAuthenticationTest.class.getClassLoader(),
                new Class<?>[]{HttpSession.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getAttribute" -> values.get(args[0]);
                    case "setAttribute" -> { values.put((String) args[0], args[1]); yield null; }
                    case "getId" -> "synthetic-session-id";
                    default -> null;
                });
    }

    private static HttpServletRequest request(String path, HttpSession session, boolean create,
            Map<String, Object> attributes) {
        return (HttpServletRequest) Proxy.newProxyInstance(GuestSessionAuthenticationTest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getServletPath" -> path;
                    case "getSession" -> {
                        if (args == null || (boolean) args[0] != create) yield null;
                        yield session;
                    }
                    case "setAttribute" -> { attributes.put((String) args[0], args[1]); yield null; }
                    case "getAttribute" -> attributes.get(args[0]);
                    default -> null;
                });
    }

    private static HttpServletResponse response(StringWriter body, List<Cookie> cookies, AtomicInteger status) {
        PrintWriter writer = new PrintWriter(body);
        return (HttpServletResponse) Proxy.newProxyInstance(GuestSessionAuthenticationTest.class.getClassLoader(),
                new Class<?>[]{HttpServletResponse.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getWriter" -> writer;
                    case "addCookie" -> { cookies.add((Cookie) args[0]); yield null; }
                    case "setStatus" -> { status.set((int) args[0]); yield null; }
                    default -> null;
                });
    }

    private static final class TestGuestLoginController extends GuestLoginController {
        void post(HttpServletRequest request, HttpServletResponse response) throws Exception {
            doPost(request, response);
        }
    }
}
