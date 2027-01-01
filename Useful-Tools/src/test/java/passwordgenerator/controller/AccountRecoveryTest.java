package passwordgenerator.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import common.DatabaseUtils;
import common.dao.RoleDAO;
import common.filter.AdminFilter;
import common.filter.AuthFilter;
import common.filter.CsrfFilter;
import common.filter.GuestRestrictionFilter;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import passwordgenerator.dao.PasswordHistoryDAO;
import passwordgenerator.dao.UserDAO;
import passwordgenerator.utilities.HashingUtils;
import passwordgenerator.utilities.LoginUtils;

/** Drives the real filters, servlets and a file-backed SQLite database. */
class AccountRecoveryTest {
    private static final String OLD = "Original#1";
    private static final String NEW = "Replaced#2";
    private static final String CSRF = "synthetic-csrf";
    private static final HttpServlet ADMIN = new AdminRecoveryCodeController();
    private static final HttpServlet VERIFY = new ForgotPasswordRecoveryController();
    private static final HttpServlet RESET = new ForgotPasswordController();
    private static final HttpServlet CHANGE = new UpdatePasswordController();

    @BeforeAll
    static void requireIsolatedDatabase() {
        assertNotNull(System.getenv("SQLITE_DB_PATH"), "Run through Maven, which points SQLITE_DB_PATH at target/");
    }

    // ── Admin reset ─────────────────────────────────────────────────────────

    @Test
    void adminResetIssuesAWorkingCodeAndInvalidatesThePreviousOne() throws Exception {
        String admin = account("admin");
        String user = account("user");
        String previous = issueCode(user);

        Reply reply = adminReset(admin, "admin", CSRF, "{\"username\":\"" + user + "\"}");

        assertEquals(200, reply.status);
        assertEquals(user, reply.data("username"));
        String issued = reply.data("recoveryCode");
        assertNotEquals(previous, issued);
        assertEquals(401, verify(user, previous).status);
        assertEquals(200, verify(user, issued).status);
        assertEquals(200, reset(user, issued, NEW).status);
    }

    @Test
    void adminResetIsRefusedForEveryoneElse() throws Exception {
        String admin = account("admin");
        String user = account("user");
        String code = issueCode(user);
        String body = "{\"username\":\"" + user + "\"}";

        assertEquals(401, adminReset(null, null, null, body).status);
        assertEquals("FORBIDDEN", adminReset(user, "user", CSRF, body).error());
        assertEquals("GUEST_RESTRICTED", adminReset("Guest User", "guest", CSRF, body).error());
        assertEquals("CSRF_INVALID", adminReset(admin, "admin", "wrong", body).error());
        // Session still says admin, but the role was revoked in the database.
        Reply demoted = adminReset(user, "admin", CSRF, body);
        assertEquals(403, demoted.status);
        assertEquals("FORBIDDEN", demoted.error());

        assertTrue(UserDAO.verifyRecoveryCode(user, code), "Refused requests must not replace the code");
    }

    @Test
    void adminResetRejectsUnknownUsersAndBadBodies() throws Exception {
        String admin = account("admin");
        assertEquals(404, adminReset(admin, "admin", CSRF, "{\"username\":\"missing-" + UUID.randomUUID() + "\"}").status);
        for (String body : List.of("", "not json", "[]", "{}", "{\"username\":\" \"}", "{\"username\":null}")) {
            assertEquals("USERNAME_REQUIRED", adminReset(admin, "admin", CSRF, body).error(), body);
        }
    }

    // ── Single-use recovery codes ───────────────────────────────────────────

    @Test
    void recoveryCodeWorksOnceAndIsReplaced() throws Exception {
        String user = account("user");
        String code = issueCode(user);
        for (int i = 0; i < 5; i++) UserDAO.recordFailedLogin(user);
        assertTrue(UserDAO.getLockStatus(user).locked);

        assertEquals(200, verify(user, code).status, "Checking a code must not use it up");
        Reply first = reset(user, code, NEW);
        assertEquals(200, first.status);
        assertTrue(passwordIs(user, NEW));
        assertFalse(UserDAO.getLockStatus(user).locked, "The owner can sign in right after recovering");

        assertEquals("INVALID_RECOVERY_CODE", verify(user, code).error());
        assertEquals("INVALID_RECOVERY_CODE", reset(user, code, "Another#3").error());
        assertTrue(passwordIs(user, NEW));

        String replacement = first.data("recoveryCode");
        assertNotEquals(code, replacement);
        assertEquals("PASSWORD_RECENTLY_USED", reset(user, replacement, NEW).error());
        assertEquals(200, reset(user, replacement, "Another#3").status);
    }

    @Test
    void rejectedPasswordDoesNotUseUpTheCode() throws Exception {
        String user = account("user");
        String code = issueCode(user);
        assertEquals("PASSWORD_TOO_SHORT", reset(user, code, "A#1").error());
        assertEquals("PASSWORD_WEAK", reset(user, code, "alllowercase").error());
        assertEquals(200, reset(user, code, NEW).status);
    }

    @Test
    void concurrentResetsWithOneCodeSucceedOnlyOnce() throws Exception {
        String user = account("user");
        String code = issueCode(user);
        List<Callable<Reply>> attempts = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            String password = "Concurrent#" + i;
            attempts.add(() -> reset(user, code, password));
        }
        var pool = Executors.newFixedThreadPool(attempts.size());
        try {
            int succeeded = 0;
            for (var result : pool.invokeAll(attempts)) {
                Reply reply = result.get();
                if (reply.status == 200) succeeded++;
                else assertEquals("INVALID_RECOVERY_CODE", reply.error());
            }
            assertEquals(1, succeeded);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(2, PasswordHistoryDAO.getRecentHashes(user, 10).size(), "Only the winner is recorded");
    }

    // ── Logged-in password change ───────────────────────────────────────────

    @Test
    void changeRequiresTheCurrentPassword() throws Exception {
        String user = account("user");

        Reply missing = change(user, null, NEW);
        assertEquals(400, missing.status);
        assertEquals("MISSING_PARAMETERS", missing.error());
        Reply wrong = change(user, "Wrong#123", NEW);
        assertEquals(403, wrong.status, "401 would make the frontend end a valid session");
        assertEquals("INCORRECT_CURRENT_PASSWORD", wrong.error());
        // The history check must not reveal anything before the current password is proven.
        assertEquals("INCORRECT_CURRENT_PASSWORD", change(user, "Wrong#123", OLD).error());
        assertTrue(passwordIs(user, OLD));

        assertEquals(200, change(user, OLD, NEW).status);
        assertTrue(passwordIs(user, NEW));
        assertEquals("PASSWORD_RECENTLY_USED", change(user, NEW, OLD).error());
    }

    @Test
    void repeatedWrongCurrentPasswordsLockTheAccount() throws Exception {
        String user = account("user");
        for (int i = 0; i < 5; i++) {
            assertEquals("INCORRECT_CURRENT_PASSWORD", change(user, "Wrong#123", NEW).error());
        }
        assertEquals("ACCOUNT_LOCKED", change(user, OLD, NEW).error());
        assertTrue(passwordIs(user, OLD));
    }

    // ── Fixtures ────────────────────────────────────────────────────────────

    private static String account(String role) throws Exception {
        String username = "recovery-" + UUID.randomUUID();
        assertEquals(UserDAO.RegistrationResult.CREATED, UserDAO.registerUser(username, OLD));
        PasswordHistoryDAO.addToHistory(username, HashingUtils.generateHashedPassword(OLD));
        try (Connection db = DatabaseUtils.getSQLite3Connection()) {
            RoleDAO.ensureSchema(db);
            try (PreparedStatement update = db.prepareStatement("UPDATE user_table SET role = ? WHERE username = ?")) {
                update.setString(1, role);
                update.setString(2, username);
                assertEquals(1, update.executeUpdate());
            }
        }
        return username;
    }

    private static String issueCode(String username) {
        String code = UUID.randomUUID().toString();
        assertTrue(UserDAO.storeRecoveryCode(username, HashingUtils.generateHashedPassword(code)));
        return code;
    }

    private static boolean passwordIs(String username, String password) {
        return LoginUtils.verifyUser(password, UserDAO.getStoredHashPassword(username));
    }

    private static Reply adminReset(String username, String role, String csrf, String json) throws Exception {
        return post(ADMIN, "/api/admin/users/recovery-code", username, role, csrf, Map.of(), json);
    }

    private static Reply verify(String username, String code) throws Exception {
        return post(VERIFY, "/api/auth/forgot-password/recovery-code", null, null, null,
                Map.of("username", username, "recoveryCode", code), "");
    }

    private static Reply reset(String username, String code, String password) throws Exception {
        return post(RESET, "/api/auth/forgot-password", null, null, null,
                Map.of("username", username, "recoveryCode", code, "newPassword", password), "");
    }

    private static Reply change(String username, String current, String updated) throws Exception {
        return post(CHANGE, "/api/auth/update-password", username, "user", CSRF,
                current == null ? Map.of("updated_password", updated)
                        : Map.of("current_password", current, "updated_password", updated), "");
    }

    private record Reply(int status, JsonObject body) {
        String error() { return body.get("errorCode").getAsString(); }
        String data(String key) { return body.getAsJsonObject("data").get(key).getAsString(); }
    }

    /** Sends a request through the filters in web.xml order to the servlet mapped at {@code path}. */
    private static Reply post(HttpServlet servlet, String path, String username, String role, String csrf,
            Map<String, String> parameters, String body) throws Exception {
        WebServlet mapping = servlet.getClass().getAnnotation(WebServlet.class);
        assertEquals(List.of(path), List.of(mapping.value()), "Servlet must be mapped where the frontend calls it");

        HttpSession session = username == null ? null : proxy(HttpSession.class, (name, args) ->
                !name.equals("getAttribute") ? null : switch ((String) args[0]) {
                    case "username" -> username;
                    case "role" -> role;
                    case "csrfToken" -> CSRF;
                    default -> null;
                });
        var input = new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
        HttpServletRequest request = proxy(HttpServletRequest.class, (name, args) -> switch (name) {
            case "getMethod" -> "POST";
            case "getServletPath" -> path;
            case "getProtocol" -> "HTTP/1.1";
            case "getSession" -> session;
            case "getHeader" -> "X-XSRF-TOKEN".equals(args[0]) ? csrf : null;
            case "getParameter" -> parameters.get(args[0]);
            case "getInputStream" -> new ServletInputStream() {
                @Override public int read() { return input.read(); }
                @Override public boolean isFinished() { return input.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { }
            };
            default -> null;
        });
        StringWriter output = new StringWriter();
        PrintWriter writer = new PrintWriter(output);
        AtomicInteger status = new AtomicInteger(200);
        HttpServletResponse response = proxy(HttpServletResponse.class, (name, args) -> {
            if (name.equals("setStatus")) status.set((int) args[0]);
            return name.equals("getWriter") ? writer : null;
        });

        FilterChain chain = servlet::service;
        Filter[] filters = {new AuthFilter(), new GuestRestrictionFilter(), new AdminFilter(), new CsrfFilter()};
        for (int i = filters.length - 1; i >= 0; i--) {
            Filter filter = filters[i];
            FilterChain next = chain;
            chain = (req, res) -> filter.doFilter(req, res, next);
        }
        chain.doFilter(request, response);
        return new Reply(status.get(), JsonParser.parseString(output.toString()).getAsJsonObject());
    }

    private interface Handler { Object call(String name, Object[] args); }

    private static <T> T proxy(Class<T> type, Handler handler) {
        return type.cast(Proxy.newProxyInstance(AccountRecoveryTest.class.getClassLoader(), new Class<?>[]{type},
                (self, method, args) -> handler.call(method.getName(), args)));
    }
}
