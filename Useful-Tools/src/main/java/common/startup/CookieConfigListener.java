package common.startup;

import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.SessionCookieConfig;
import jakarta.servlet.annotation.WebListener;

/**
 * CookieConfigListener — Configures session cookie attributes at startup.
 *
 * Configure Tomcat's single container-managed JSESSIONID cookie directly.
 * Servlet 6.0 supports arbitrary session-cookie attributes, including SameSite.
 *
 * This listener runs before requests. SameSiteFilter separately configures
 * application-created cookies such as XSRF-TOKEN.
 */
@WebListener
public class CookieConfigListener implements ServletContextListener {

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        ServletContext context = sce.getServletContext();
        if (common.AppConfig.isLocal()) {
            common.AppConfig.localDirectory();
            SessionCookieConfig cookie = context.getSessionCookieConfig();
            cookie.setSecure(false);
            cookie.setHttpOnly(true);
            cookie.setPath("/");
            cookie.setAttribute("SameSite", "Lax");
            return;
        }
        
        System.out.println("[CookieConfigListener] Initializing session cookie configuration");
        
        try {
            // Configure SessionCookieConfig - this controls JSESSIONID cookie
            SessionCookieConfig sessionCookieConfig = context.getSessionCookieConfig();
            
            System.out.println("[CookieConfigListener] Current SessionCookieConfig:");
            System.out.println("  ├─ Secure: " + sessionCookieConfig.isSecure());
            System.out.println("  ├─ HttpOnly: " + sessionCookieConfig.isHttpOnly());
            
            // Enable Secure flag for HTTPS (should already be true from web.xml, but ensure it)
            if (!sessionCookieConfig.isSecure()) {
                sessionCookieConfig.setSecure(true);
                System.out.println("[CookieConfigListener] Set SessionCookieConfig.Secure = true");
            }
            
            // Enable HttpOnly flag (should already be true from web.xml, but ensure it)
            if (!sessionCookieConfig.isHttpOnly()) {
                sessionCookieConfig.setHttpOnly(true);
                System.out.println("[CookieConfigListener] Set SessionCookieConfig.HttpOnly = true");
            }
            sessionCookieConfig.setPath("/");
            sessionCookieConfig.setAttribute("SameSite", "None");
            
            System.out.println("[CookieConfigListener] Updated SessionCookieConfig:");
            System.out.println("  ├─ Secure: " + sessionCookieConfig.isSecure());
            System.out.println("  ├─ HttpOnly: " + sessionCookieConfig.isHttpOnly());
            System.out.println("  └─ SameSite: " + sessionCookieConfig.getAttribute("SameSite"));
            
        } catch (Exception e) {
            throw new IllegalStateException("Failed to configure secure session cookie attributes", e);
        }
        System.out.println("[CookieConfigListener] Session cookie configuration complete");
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        // No cleanup needed
    }
}
