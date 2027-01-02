package usage;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tells open usage dashboards that their user's numbers changed, so a waiting
 * request can answer at once instead of on the next poll.
 *
 * Signals live in this process only. That matches the single backend instance
 * that owns the SQLite file; with more instances a dashboard would still
 * refresh whenever its request reaches the hold time in UsageController.
 */
public final class UsageSignals {

    /** More open dashboards than this per user release the oldest one early. */
    static final int MAX_WAITERS_PER_USER = 5;

    // Distinguishes versions from before a restart, when counters begin again.
    private static final String BOOT = UUID.randomUUID().toString().substring(0, 8);
    private static final Map<String, Long> CHANGES = new HashMap<>();
    private static final Map<String, Deque<CompletableFuture<Void>>> WAITERS = new HashMap<>();

    private UsageSignals() { }

    /** Read this before querying, so a change during the query is not missed. */
    public static synchronized String version(String username) {
        return BOOT + "-" + CHANGES.getOrDefault(username, 0L);
    }

    /** Call after a user's usage data is written or deleted. */
    public static void changed(String username) {
        if (username == null) return;
        Deque<CompletableFuture<Void>> released;
        synchronized (UsageSignals.class) {
            CHANGES.merge(username, 1L, Long::sum);
            released = WAITERS.remove(username);
        }
        if (released != null) released.forEach(waiter -> waiter.complete(null));
    }

    /** Completes when the user's data differs from {@code seen}; already complete if it does now. */
    static CompletableFuture<Void> after(String username, String seen) {
        CompletableFuture<Void> waiter = new CompletableFuture<>();
        CompletableFuture<Void> oldest = null;
        synchronized (UsageSignals.class) {
            if (!version(username).equals(seen)) return CompletableFuture.completedFuture(null);
            Deque<CompletableFuture<Void>> waiting = WAITERS.computeIfAbsent(username, k -> new ArrayDeque<>());
            if (waiting.size() >= MAX_WAITERS_PER_USER) oldest = waiting.pollFirst();
            waiting.addLast(waiter);
        }
        if (oldest != null) oldest.complete(null);
        // Also covers waiters that end by timeout.
        waiter.whenComplete((done, error) -> forget(username, waiter));
        return waiter;
    }

    private static synchronized void forget(String username, CompletableFuture<Void> waiter) {
        Deque<CompletableFuture<Void>> waiting = WAITERS.get(username);
        if (waiting == null) return;
        waiting.remove(waiter);
        if (waiting.isEmpty()) WAITERS.remove(username);
    }

    static synchronized int waiting(String username) {
        Deque<CompletableFuture<Void>> waiting = WAITERS.get(username);
        return waiting == null ? 0 : waiting.size();
    }
}
