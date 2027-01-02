package usage;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

class UsageSignalsTest {

    @Test
    void aWaiterIsReleasedByItsOwnUsersChangeOnly() {
        String seen = UsageSignals.version("signal-A");
        CompletableFuture<Void> waiter = UsageSignals.after("signal-A", seen);
        UsageSignals.changed("signal-B");
        assertFalse(waiter.isDone());
        UsageSignals.changed("signal-A");
        assertTrue(waiter.isDone());
        assertNotEquals(seen, UsageSignals.version("signal-A"));
        // A change between two polls, or a version from before a restart, answers at once.
        assertTrue(UsageSignals.after("signal-A", seen).isDone());
        assertTrue(UsageSignals.after("signal-A", "oldboot-1").isDone());
    }

    @Test
    void waitersAreCappedPerUserAndForgottenOnTimeout() throws Exception {
        String seen = UsageSignals.version("signal-C");
        List<CompletableFuture<Void>> waiters = new ArrayList<>();
        for (int i = 0; i <= UsageSignals.MAX_WAITERS_PER_USER; i++) waiters.add(UsageSignals.after("signal-C", seen));
        assertTrue(waiters.get(0).isDone());
        assertFalse(waiters.get(1).isDone());
        assertEquals(UsageSignals.MAX_WAITERS_PER_USER, UsageSignals.waiting("signal-C"));
        for (var waiter : waiters) waiter.completeOnTimeout(null, 1, TimeUnit.MILLISECONDS).get(5, TimeUnit.SECONDS);
        // forget() runs just after completion, on the timer thread.
        for (int i = 0; i < 100 && UsageSignals.waiting("signal-C") > 0; i++) Thread.sleep(10);
        assertEquals(0, UsageSignals.waiting("signal-C"));
    }

    /** One filter without async support in front of the servlet makes every dashboard request fail. */
    @Test
    void everyFilterInFrontOfTheServletSupportsAsync() throws Exception {
        var xml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(Path.of("src/main/webapp/WEB-INF/web.xml").toFile());
        List<String> async = new ArrayList<>();
        var filters = xml.getElementsByTagName("filter");
        for (int i = 0; i < filters.getLength(); i++) {
            Element filter = (Element) filters.item(i);
            if (filter.getElementsByTagName("async-supported").getLength() == 1
                    && text(filter, "async-supported").equals("true")) async.add(text(filter, "filter-name"));
        }
        var mappings = xml.getElementsByTagName("filter-mapping");
        for (int i = 0; i < mappings.getLength(); i++) {
            Element mapping = (Element) mappings.item(i);
            String prefix = text(mapping, "url-pattern").replace("*", "");
            if ("/api/user/usage".startsWith(prefix)) {
                assertTrue(async.contains(text(mapping, "filter-name")), text(mapping, "filter-name"));
            }
        }
    }

    private static String text(Element parent, String tag) {
        return parent.getElementsByTagName(tag).item(0).getTextContent().trim();
    }
}
