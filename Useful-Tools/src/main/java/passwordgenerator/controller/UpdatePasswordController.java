package passwordgenerator.controller;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.LinkedHashMap;
import java.util.List;

import org.mindrot.jbcrypt.BCrypt;

import com.google.gson.Gson;

import common.AccountSessions;
import common.ApiResponse;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import passwordgenerator.dao.PasswordHistoryDAO;
import passwordgenerator.dao.UserDAO;
import passwordgenerator.utilities.LoginUtils;

/**
 * Sprint 6 addition: password reuse prevention.
 *
 * Before accepting a new password, the controller fetches the last 5 BCrypt
 * hashes from password_history and calls BCrypt.checkpw() against each one.
 * If any hash matches, the request is rejected with PASSWORD_RECENTLY_USED
 * (HTTP 409 Conflict).
 *
 * On acceptance, the new hash is both written to user_table (existing) and
 * appended to password_history (new), keeping the history current.
 *
 * The current password is required, so an unattended or hijacked session is not
 * enough to take over the account.
 *
 * Security note: username is read from the HTTP session only — never from
 * request parameters (prevents one authenticated user from changing another
 * user's password).
 */
@WebServlet("/api/auth/update-password")
public class UpdatePasswordController extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int HISTORY_DEPTH = 5;
    private final Gson gson = new Gson();

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {

        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");

        // Not try-with-resources: that would commit the response before the catch runs.
        PrintWriter out = response.getWriter();
        try {

            // ── 1. Authenticate via session ────────────────────────────────
            HttpSession session = request.getSession(false);
            String username = (session != null)
                    ? (String) session.getAttribute("username")
                    : null;

            if (username == null || username.isBlank()) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                out.print(gson.toJson(ApiResponse.fail(
                        "You must be logged in to update your password.",
                        "UNAUTHENTICATED")));
                return;
            }

            // ── 2. Validate parameters ─────────────────────────────────────
            String currentPassword = request.getParameter("current_password");
            String updatedPassword = request.getParameter("updated_password");

            if (currentPassword == null || currentPassword.isEmpty()
                    || updatedPassword == null || updatedPassword.isBlank()) {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                out.print(gson.toJson(ApiResponse.fail(
                        "current_password and updated_password are required.",
                        "MISSING_PARAMETERS")));
                return;
            }

            if (updatedPassword.length() < MIN_PASSWORD_LENGTH) {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                out.print(gson.toJson(ApiResponse.fail(
                        "New password must be at least " + MIN_PASSWORD_LENGTH
                        + " characters.", "PASSWORD_TOO_SHORT")));
                return;
            }

            // ── 3. Verify the current password ─────────────────────────────
            // Wrong guesses count towards the same lockout as failed logins.
            // Failures use 403, not 401: the session itself is still valid and
            // the frontend signs the user out on a 401.
            if (UserDAO.getLockStatus(username).locked) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                out.print(gson.toJson(ApiResponse.fail(
                        "Account temporarily locked due to too many failed attempts. "
                        + "Please try again later.", "ACCOUNT_LOCKED")));
                return;
            }

            String storedHash = UserDAO.getStoredHashPassword(username);
            if (storedHash == null || storedHash.isBlank()) {
                response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                out.print(gson.toJson(ApiResponse.fail(
                        "Account not found.", "USER_NOT_FOUND")));
                return;
            }

            if (!LoginUtils.verifyUser(currentPassword, storedHash)) {
                UserDAO.recordFailedLogin(username);
                writeIncorrectCurrentPassword(response, out);
                return;
            }
            UserDAO.resetFailedAttempts(username);

            // ── 4. Password history check (Sprint 6) ──────────────────────
            List<String> recentHashes =
                    PasswordHistoryDAO.getRecentHashes(username, HISTORY_DEPTH);
            for (String historicHash : recentHashes) {
                if (BCrypt.checkpw(updatedPassword, historicHash)) {
                    response.setStatus(HttpServletResponse.SC_CONFLICT); // 409
                    out.print(gson.toJson(ApiResponse.fail(
                            "This password was recently used. Please choose a different password.",
                            "PASSWORD_RECENTLY_USED")));
                    return;
                }
            }

            // ── 5. Apply the update and record it in history ───────────────
            if (!UserDAO.changePassword(username, storedHash, updatedPassword)) {
                // The password was changed elsewhere since it was verified above.
                writeIncorrectCurrentPassword(response, out);
                return;
            }

            LinkedHashMap<String, String> data = new LinkedHashMap<>();
            data.put("message",
                    "Password updated successfully. Please log in with your new password.");

            response.setStatus(HttpServletResponse.SC_OK);
            // A session opened with the old password must not keep access to the vault.
            AccountSessions.invalidateOthers(username, session);
            out.print(gson.toJson(ApiResponse.ok(data)));

        } catch (Exception e) {
            e.printStackTrace();
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            out.print(gson.toJson(ApiResponse.fail(
                    "Failed to update the password. Please try again.",
                    "INTERNAL_ERROR")));
        }
    }

    private void writeIncorrectCurrentPassword(HttpServletResponse response, PrintWriter out) {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        out.print(gson.toJson(ApiResponse.fail(
                "Current password is incorrect.", "INCORRECT_CURRENT_PASSWORD")));
    }
}
