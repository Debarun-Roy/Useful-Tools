package passwordgenerator.controller;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.UUID;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import common.ApiResponse;
import common.UserContext;
import common.dao.RoleDAO;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import passwordgenerator.dao.UserDAO;
import passwordgenerator.utilities.HashingUtils;

/**
 * Issues a new recovery code for a user who has lost theirs.
 *
 * POST /api/admin/users/recovery-code
 *   Body (JSON): { "username": "..." }
 *   Response 200: { "success": true, "data": { "username": "...", "recoveryCode": "..." } }
 *
 * The raw code appears only in this response. Only its BCrypt hash is stored,
 * replacing the previous one, which stops working immediately.
 *
 * AdminFilter already requires role=admin in the session. Because a recovery
 * code is enough to take over an account, this endpoint also checks the role
 * in the database, so a demoted admin's open session cannot use it.
 */
@WebServlet("/api/admin/users/recovery-code")
public class AdminRecoveryCodeController extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private final Gson gson = new Gson();

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {

        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");

        try {
            if (!UserContext.isAdmin()
                    || !UserContext.ROLE_ADMIN.equals(RoleDAO.getRole(UserContext.get()))) {
                writeError(response, HttpServletResponse.SC_FORBIDDEN,
                        "Administrator access required.", "FORBIDDEN");
                return;
            }

            String username = readUsername(request);
            if (username == null || username.isBlank()) {
                writeError(response, HttpServletResponse.SC_BAD_REQUEST,
                        "Username is required.", "USERNAME_REQUIRED");
                return;
            }

            if (!UserDAO.checkIfUserExists(username)) {
                writeError(response, HttpServletResponse.SC_NOT_FOUND,
                        "No account found for this username.", "USER_NOT_FOUND");
                return;
            }

            String recoveryCode = UUID.randomUUID().toString();
            if (!UserDAO.storeRecoveryCode(username, HashingUtils.generateHashedPassword(recoveryCode))) {
                throw new IllegalStateException("Recovery code was not stored");
            }

            LinkedHashMap<String, String> data = new LinkedHashMap<>();
            data.put("username", username);
            data.put("recoveryCode", recoveryCode);

            response.setStatus(HttpServletResponse.SC_OK);
            response.getWriter().print(gson.toJson(ApiResponse.ok(data)));

        } catch (Exception e) {
            e.printStackTrace();
            writeError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    "Failed to reset the recovery code.", "INTERNAL_ERROR");
        }
    }

    /** Returns null for a missing, malformed or non-string username. */
    private String readUsername(HttpServletRequest request) throws IOException {
        try (InputStreamReader reader = new InputStreamReader(
                request.getInputStream(), StandardCharsets.UTF_8)) {
            JsonObject body = JsonParser.parseReader(reader).getAsJsonObject();
            return body.has("username") ? body.get("username").getAsString() : null;
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    private void writeError(HttpServletResponse response, int status, String message, String code)
            throws IOException {
        response.setStatus(status);
        response.getWriter().print(gson.toJson(ApiResponse.fail(message, code)));
    }
}
