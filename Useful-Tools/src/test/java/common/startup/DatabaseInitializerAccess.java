package common.startup;

/** Gives tests in other packages the real startup schema. */
public final class DatabaseInitializerAccess {
    private DatabaseInitializerAccess() { }

    public static void initialize(java.sql.Connection connection) throws java.sql.SQLException {
        DatabaseInitializer.initializeDatabase(connection, null);
    }
}
