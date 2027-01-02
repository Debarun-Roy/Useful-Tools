package local;

import java.nio.file.*;
import java.sql.Connection;
import java.util.Map;
import org.apache.catalina.startup.Tomcat;
import org.apache.catalina.core.StandardContext;
import com.google.gson.Gson;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;

/** Development container only. Never compiled into the application WAR. */
public final class Server {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]).toRealPath();
        Path run = Path.of(args[1]).toRealPath();
        Path local = root.resolve(".local").toRealPath();
        if (!run.startsWith(local.resolve("runs")) || !"local".equals(System.getenv("UT_PROFILE"))
                || !local.equals(Path.of(System.getenv("UT_LOCAL_DIR")).toRealPath())
                || System.getenv("RAILWAY_ENVIRONMENT_ID") != null || System.getenv("VERCEL") != null) {
            throw new IllegalStateException("Dedicated localhost launcher required");
        }
        System.setProperty("usefultools.local.launcher", "true");
        Path expanded = Files.createDirectories(run.resolve("webapp"));
        try (var zip = new java.util.zip.ZipInputStream(Files.newInputStream(root.resolve("Useful-Tools/target/UsefulTools.war")))) {
            java.util.zip.ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                Path target = expanded.resolve(entry.getName()).normalize();
                if (!target.startsWith(expanded)) throw new IllegalArgumentException("Invalid WAR path");
                if (entry.isDirectory()) Files.createDirectories(target);
                else { Files.createDirectories(target.getParent()); Files.copy(zip, target); }
            }
        }
        installFrontend(root, root.resolve("usefultools-frontend/dist"), expanded);
        Tomcat tomcat = new Tomcat();
        tomcat.setBaseDir(run.resolve("tomcat").toString());
        tomcat.setPort(8080);
        tomcat.getConnector().setProperty("address", "127.0.0.1");
        var context = (StandardContext) tomcat.addWebapp("", expanded.toString());
        addSpaFallback(context);
        context.setFailCtxIfServletStartFails(true);
        try {
            tomcat.start();
            if (!context.getState().isAvailable() || !tomcat.getConnector().getState().isAvailable()) throw new IllegalStateException("Application startup failed");
            var loader = context.getLoader().getClassLoader();
            // EmoteUtils migrations are deliberately explicit in production. The
            // guarded localhost runner owns a disposable, isolated database, so
            // install its packaged catalog here without changing hosted startup.
            try (Connection db = (Connection) Class.forName("common.DatabaseUtils", true, loader)
                    .getMethod("getSQLite3Connection").invoke(null)) {
                if (db == null) throw new IllegalStateException("Local database unavailable");
                invoke(loader, "emotes.EmoteMigration", "migrate", new Class<?>[]{Connection.class}, db);
                invoke(loader, "emotes.PrivateMigration", "migrate", new Class<?>[]{Connection.class}, db);
                invoke(loader, "emotes.CatalogImport", "install", new Class<?>[]{Connection.class}, db);
                db.setAutoCommit(false);
                try (var st = db.createStatement()) {
                    st.execute("CREATE TABLE IF NOT EXISTS local_seed(version INTEGER PRIMARY KEY)");
                    int inserted = st.executeUpdate("INSERT OR IGNORE INTO local_seed VALUES(1)");
                    if (inserted == 1) st.executeUpdate("UPDATE tool_toggles SET enabled=1 WHERE tool_path IN ('/backend-support','/emote-utils')");
                    st.executeUpdate("UPDATE tool_toggles SET enabled=1 WHERE tool_path='/emote-utils'");
                    // No user accounts or production rows are seeded.
                }
                db.commit();
            }
            Files.writeString(run.resolve("backend-ready.json"), new Gson().toJson(Map.of(
                    "origin", "http://localhost:8080", "context", "/", "profile", "local")));
            while (!Files.exists(run.resolve("stop"))) Thread.sleep(200);
        } finally {
            tomcat.stop();
            tomcat.destroy();
            Files.deleteIfExists(run.resolve("backend-ready.json"));
        }
    }

    private static void installFrontend(Path repository, Path distribution, Path webapp) throws Exception {
        Path source = distribution.toRealPath();
        Path repo = repository.toRealPath();
        Path destination = webapp.toRealPath();
        Path index = source.resolve("index.html");
        if (!Files.isRegularFile(index) || !source.startsWith(repo)) {
            throw new IllegalStateException("Built frontend dist/index.html is missing or outside the repository");
        }
        try (var paths = Files.walk(source)) {
            for (Path path : paths.toList()) {
                if (Files.isSymbolicLink(path)) throw new IllegalStateException("Frontend build contains a symbolic link");
                Path target = destination.resolve(source.relativize(path)).normalize();
                if (!target.startsWith(destination)) throw new IllegalStateException("Invalid frontend deployment path");
                if (Files.isDirectory(path)) Files.createDirectories(target);
                else if (Files.isRegularFile(path)) {
                    Files.createDirectories(target.getParent());
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING);
                } else throw new IllegalStateException("Unsupported frontend deployment entry");
            }
        }
        System.out.println("[LocalServer] Installed Vite dist into the ROOT web application");
    }

    private static void addSpaFallback(StandardContext context) {
        String name = "LocalSpaFallbackFilter";
        var definition = new org.apache.tomcat.util.descriptor.web.FilterDef();
        definition.setFilterName(name);
        definition.setFilterClass(SpaFallbackFilter.class.getName());
        definition.setAsyncSupported("true");
        context.addFilterDef(definition);
        var mapping = new org.apache.tomcat.util.descriptor.web.FilterMap();
        mapping.setFilterName(name);
        mapping.addURLPattern("/*");
        mapping.setDispatcher(DispatcherType.REQUEST.name());
        context.addFilterMapBefore(mapping);
    }

    /** Local-only fallback for BrowserRouter paths; API and file paths retain normal Tomcat handling. */
    public static final class SpaFallbackFilter implements Filter {
        @Override public void init(FilterConfig config) { }
        @Override public void destroy() { }

        @Override
        public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
                throws java.io.IOException, ServletException {
            HttpServletRequest http = (HttpServletRequest) request;
            String path = http.getServletPath();
            boolean api = path.equals("/api") || path.startsWith("/api/");
            boolean internal = path.startsWith("/WEB-INF/") || path.startsWith("/META-INF/");
            String tail = path.substring(path.lastIndexOf('/') + 1);
            boolean route = path.equals("/") || !tail.contains(".");
            if (!api && !internal && route
                    && ("GET".equals(http.getMethod()) || "HEAD".equals(http.getMethod()))) {
                request.getRequestDispatcher("/index.html").forward(request, response);
                return;
            }
            chain.doFilter(request, response);
        }
    }

    private static void invoke(ClassLoader loader, String className, String method,
                               Class<?>[] parameterTypes, Object... arguments) throws Exception {
        try {
            Class.forName(className, true, loader).getMethod(method, parameterTypes).invoke(null, arguments);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception exception) throw exception;
            throw new IllegalStateException("Local EmoteUtils initialization failed", cause);
        }
    }
}
