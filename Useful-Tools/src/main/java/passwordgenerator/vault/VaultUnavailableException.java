package passwordgenerator.vault;

/** The server key is missing, malformed, or not the one that protects this database. */
public final class VaultUnavailableException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public VaultUnavailableException(String message) { super(message); }
}
