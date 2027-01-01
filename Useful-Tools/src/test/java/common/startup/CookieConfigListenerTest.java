package common.startup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.SessionCookieConfig;
import org.junit.jupiter.api.Test;

class CookieConfigListenerTest {
    @Test
    void configuresContainerSessionCookieForSecureCrossSiteRequests() {
        Map<String, String> attributes = new HashMap<>();
        boolean[] flags = new boolean[2];
        String[] path = new String[1];
        SessionCookieConfig cookieConfig = (SessionCookieConfig) Proxy.newProxyInstance(
                SessionCookieConfig.class.getClassLoader(),
                new Class<?>[]{SessionCookieConfig.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isSecure" -> flags[0];
                    case "isHttpOnly" -> flags[1];
                    case "setSecure" -> { flags[0] = (boolean) args[0]; yield null; }
                    case "setHttpOnly" -> { flags[1] = (boolean) args[0]; yield null; }
                    case "setPath" -> { path[0] = (String) args[0]; yield null; }
                    case "setAttribute" -> { attributes.put((String) args[0], (String) args[1]); yield null; }
                    case "getAttribute" -> attributes.get((String) args[0]);
                    default -> null;
                });
        ServletContext context = (ServletContext) Proxy.newProxyInstance(
                ServletContext.class.getClassLoader(),
                new Class<?>[]{ServletContext.class},
                (proxy, method, args) -> method.getName().equals("getSessionCookieConfig") ? cookieConfig : null);

        new CookieConfigListener().contextInitialized(new ServletContextEvent(context));

        assertTrue(flags[0]);
        assertTrue(flags[1]);
        assertEquals("/", path[0]);
        assertEquals("None", attributes.get("SameSite"));
        assertNull(cookieConfig.getDomain(), "Session cookie remains host-only");
    }
}
