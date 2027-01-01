package common.controller;

import java.io.IOException;
import java.sql.SQLException;

import common.DatabaseUtils;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Minimal readiness endpoint for Railway; it exposes no database details. */
@WebServlet("/healthz")
public class HealthServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("text/plain");
        response.setCharacterEncoding("UTF-8");
        try (var connection = DatabaseUtils.getSQLite3Connection(false)) {
            if (connection == null) throw new SQLException("Database connection unavailable");
            try (var statement = connection.createStatement();
                 var result = statement.executeQuery("SELECT COUNT(*) FROM units")) {
                if (!result.next()) throw new SQLException("Required schema unavailable");
            }
            response.setStatus(HttpServletResponse.SC_OK);
            response.getWriter().write("ready");
        } catch (SQLException e) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.getWriter().write("not ready");
        }
    }
}
