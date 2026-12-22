package common.filter;

import java.io.IOException;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

/**
 * Adds deployment-appropriate SameSite attributes to cookies created through
 * the application response API. Tomcat's JSESSIONID is configured separately
 * using SessionCookieConfig because container-generated cookies do not reliably
 * pass through servlet response wrappers.
 */
@WebFilter(filterName = "SameSiteFilter", urlPatterns = "/*")
public class SameSiteFilter implements Filter {

    @Override
    public void init(FilterConfig filterConfig) throws ServletException {
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response,
                        FilterChain chain)
            throws IOException, ServletException {

        if (common.AppConfig.isLocal() && request instanceof jakarta.servlet.http.HttpServletRequest localRequest) {
            String rejection = LocalRequestPolicy.rejection(localRequest);
            if (rejection != null) {
                HttpServletResponse denied = (HttpServletResponse) response;
                denied.setStatus(HttpServletResponse.SC_FORBIDDEN);
                denied.setContentType("application/json");
                denied.setCharacterEncoding("UTF-8");
                denied.setHeader("Cache-Control", "no-store");
                denied.setHeader("X-Content-Type-Options", "nosniff");
                denied.getWriter().print(new com.google.gson.Gson().toJson(
                        common.ApiResponse.fail(rejection, "LOCAL_REQUEST_REJECTED")));
                return;
            }
        }
        if (request instanceof jakarta.servlet.http.HttpServletRequest req && req.getServletPath().startsWith("/api/backend-support/")) {
            ((HttpServletResponse) response).setHeader("Cache-Control", "no-store");
            chain.doFilter(request, response);
            return;
        }
        if (response instanceof HttpServletResponse httpResponse) {
            chain.doFilter(request, new SameSiteCookieWrapper(httpResponse));
        } else {
            chain.doFilter(request, response);
        }
    }

    @Override
    public void destroy() {
    }

    /**
     * Response wrapper that adds SameSite attributes to application cookies.
     */
    private static class SameSiteCookieWrapper extends HttpServletResponseWrapper {
        
        private static final String SAMESITE_NONE = "; SameSite=None";

        public SameSiteCookieWrapper(HttpServletResponse response) {
            super(response);
        }

        /**
         * Add SameSite attributes to application cookies.
         */
        @Override
        public void addCookie(Cookie cookie) {
            // Tomcat's session cookie is configured by CookieConfigListener.
            if ("JSESSIONID".equalsIgnoreCase(cookie.getName())) {
                super.addCookie(cookie);
                return;
            }

            // Application cookies use the profile's cross-site policy.
            cookie.setAttribute("SameSite", common.AppConfig.isLocal() ? "Lax" : "None");
            cookie.setSecure(!common.AppConfig.isLocal());
            super.addCookie(cookie);
        }

        /**
         * Intercept addHeader() for Set-Cookie headers
         */
        @Override
        public void addHeader(String name, String value) {
            if ("Set-Cookie".equalsIgnoreCase(name)) {
                if (isSessionCookieHeader(value)) {
                    super.addHeader(name, value);
                    return;
                }
                value = enhanceSetCookieHeader(value);
            }
            super.addHeader(name, value);
        }

        /**
         * Intercept setHeader() for Set-Cookie headers
         */
        @Override
        public void setHeader(String name, String value) {
            if ("Set-Cookie".equalsIgnoreCase(name)) {
                if (isSessionCookieHeader(value)) {
                    super.setHeader(name, value);
                    return;
                }
                value = enhanceSetCookieHeader(value);
            }
            super.setHeader(name, value);
        }



        /**
         * Add SameSite to application Set-Cookie headers if missing.
         */
        private String enhanceSetCookieHeader(String cookieValue) {
            if (cookieValue != null && common.AppConfig.isLocal()) {
                return common.LocalCookiePolicy.rewrite(cookieValue);
            }
            if (cookieValue == null || cookieValue.toLowerCase().contains("samesite")) {
                return cookieValue;
            }
            return cookieValue + SAMESITE_NONE;
        }

        private boolean isSessionCookieHeader(String value) {
            return value != null && value.regionMatches(true, 0, "JSESSIONID=", 0, "JSESSIONID=".length());
        }
    }
}
