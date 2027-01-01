package passwordgenerator.controller;

import java.io.PrintWriter;
import java.util.logging.Logger;

import com.google.gson.Gson;

import common.ApiResponse;
import common.UnifiedLogger;
import jakarta.servlet.http.HttpServletResponse;
import passwordgenerator.vault.VaultUnavailableException;

/** Shared reply for requests that need the vault while its server key is missing or wrong. */
final class VaultErrors {

    private static final Logger logger = new UnifiedLogger().writeLogs("controller");

    private VaultErrors() { }

    static void unavailable(HttpServletResponse response, PrintWriter out, VaultUnavailableException cause) {
        logger.severe("Vault unavailable: " + cause.getMessage());
        response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        out.print(new Gson().toJson(ApiResponse.fail(
                "The password vault is temporarily unavailable. Your saved passwords were not changed.",
                "VAULT_UNAVAILABLE")));
    }
}
