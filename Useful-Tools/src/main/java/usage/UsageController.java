package usage;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import com.google.gson.Gson;

import common.ApiResponse;
import common.DatabaseUtils;
import common.UnifiedLogger;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * GET /api/user/usage?window=7|30|90&amp;tz=Asia/Kolkata&amp;since=VERSION
 *
 * The signed-in user's own usage numbers (registered accounts only; guests are
 * refused by GuestRestrictionFilter).
 *
 * Without {@code since} it answers straight away. With the version of the last
 * answer, it is a long poll: the request is parked, without holding a server
 * thread, until that user's data changes or HOLD_SECONDS pass. Either way the
 * answer is a complete snapshot.
 */
@WebServlet(urlPatterns = "/api/user/usage", asyncSupported = true)
public class UsageController extends HttpServlet {

    private static final long serialVersionUID = 1L;
    /** Well below the time limits of the proxies in front of this server. */
    static final int HOLD_SECONDS = 25;
    private static final long SAFETY_TIMEOUT_MS = (HOLD_SECONDS + 20) * 1000L;
    private static final Logger logger = new UnifiedLogger().writeLogs("dao");

    private final transient Gson gson = new Gson();
    private transient ThreadPoolExecutor workers;

    @Override
    public void init() {
        workers = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(200), task -> {
            Thread thread = new Thread(task, "usage-dashboard");
            thread.setDaemon(true);
            return thread;
        });
        workers.allowCoreThreadTimeOut(true);
    }

    @Override
    public void destroy() {
        workers.shutdownNow();
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setHeader("Cache-Control", "no-store");

        // Everything that belongs to the request is read here: its thread-bound
        // state (UserContext) is gone once the request is parked.
        HttpSession session = request.getSession(false);
        String username = owner(session);
        if (username == null) {
            write(response, 401, ApiResponse.fail("You must be logged in.", "UNAUTHENTICATED"));
            return;
        }
        String window = request.getParameter("window");
        int days = window == null ? 30 : switch (window) { case "7" -> 7; case "30" -> 30; case "90" -> 90; default -> 0; };
        if (days == 0) {
            write(response, 400, ApiResponse.fail("window must be 7, 30 or 90.", "INVALID_WINDOW"));
            return;
        }
        ZoneId zone = zone(request.getParameter("tz"));
        String since = request.getParameter("since");

        AsyncContext async = request.startAsync(request, response);
        async.setTimeout(SAFETY_TIMEOUT_MS);
        AtomicBoolean answered = new AtomicBoolean();
        async.addListener(new AsyncListener() {
            @Override public void onTimeout(AsyncEvent event) { busy(async, answered); }
            @Override public void onError(AsyncEvent event) { if (answered.compareAndSet(false, true)) async.complete(); }
            @Override public void onComplete(AsyncEvent event) { answered.set(true); }
            @Override public void onStartAsync(AsyncEvent event) { }
        });

        Runnable answer = () -> answer(async, answered, session, username, days, zone);
        try {
            if (since == null || since.isBlank()) {
                workers.execute(answer);
            } else {
                UsageSignals.after(username, since)
                        .completeOnTimeout(null, HOLD_SECONDS, TimeUnit.SECONDS)
                        .thenRunAsync(answer, workers)
                        .exceptionally(refused -> { busy(async, answered); return null; });
            }
        } catch (RejectedExecutionException full) {
            busy(async, answered);
        }
    }

    private void answer(AsyncContext async, AtomicBoolean answered, HttpSession session,
                        String username, int days, ZoneId zone) {
        // The user may have signed out, or removed the account, while this was parked.
        if (!username.equals(owner(session))) {
            finish(async, answered, 401, ApiResponse.fail("You must be logged in.", "UNAUTHENTICATED"));
            return;
        }
        String version = UsageSignals.version(username);
        try (Connection db = DatabaseUtils.getSQLite3Connection(false)) {
            if (db == null) throw new SQLException("Database unavailable");
            var data = UsageReport.build(db, username, days, zone, Instant.now());
            data.put("version", version);
            finish(async, answered, 200, ApiResponse.ok(data));
        } catch (SQLException | RuntimeException e) {
            logger.warning("Usage report failed: " + e.getClass().getSimpleName());
            finish(async, answered, 500, ApiResponse.fail("Could not load your usage.", "INTERNAL_ERROR"));
        }
    }

    private void busy(AsyncContext async, AtomicBoolean answered) {
        finish(async, answered, 503, ApiResponse.fail("The server is busy. Please try again.", "BUSY"));
    }

    private void finish(AsyncContext async, AtomicBoolean answered, int status, ApiResponse<?> body) {
        if (!answered.compareAndSet(false, true)) return;
        try {
            write((HttpServletResponse) async.getResponse(), status, body);
        } catch (IOException | RuntimeException gone) {
            // The browser closed the page; there is nobody left to answer.
        } finally {
            try { async.complete(); } catch (IllegalStateException alreadyCompleted) { /* Same. */ }
        }
    }

    private void write(HttpServletResponse response, int status, ApiResponse<?> body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().print(gson.toJson(body));
    }

    private static String owner(HttpSession session) {
        if (session == null) return null;
        try {
            return session.getAttribute("username") instanceof String name && !name.isBlank() ? name : null;
        } catch (IllegalStateException invalidated) {
            return null;
        }
    }

    private static ZoneId zone(String name) {
        try {
            return name == null || name.isBlank() ? ZoneOffset.UTC : ZoneId.of(name);
        } catch (DateTimeException unknown) {
            return ZoneOffset.UTC;
        }
    }
}
