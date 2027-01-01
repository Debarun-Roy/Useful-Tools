package common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionBindingEvent;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AccountSessionsTest {
    private final List<String> ended = new ArrayList<>();

    private HttpSession session(String id, String owner) {
        HttpSession session = (HttpSession) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpSession.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getId" -> id;
                    case "getAttribute" -> owner;
                    case "invalidate" -> { ended.add(id); yield null; }
                    case "hashCode" -> id.hashCode();
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
        new AccountSessions().attributeAdded(new HttpSessionBindingEvent(session, "username", owner));
        return session;
    }

    @Test
    void passwordChangeKeepsOnlyTheSessionThatMadeItAndResetEndsAll() {
        HttpSession current = session("current", "sessions-test-asha");
        session("other-device", "sessions-test-asha");
        session("someone-else", "sessions-test-ben");

        AccountSessions.invalidateOthers("sessions-test-asha", current);
        assertEquals(List.of("other-device"), ended);

        AccountSessions.invalidate("sessions-test-asha");
        assertEquals(List.of("other-device", "current"), ended);
    }
}
