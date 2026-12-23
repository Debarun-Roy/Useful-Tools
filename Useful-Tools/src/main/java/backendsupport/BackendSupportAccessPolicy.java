package backendsupport;

import common.dao.ToolToggleDAO.Availability;

/** Shared capability policy for the catalog response and write endpoints. */
final class BackendSupportAccessPolicy {
    record Snapshot(boolean enabled, boolean configured, boolean adminPreview,
                    boolean sampleOnly, boolean canValidate, boolean canCustom,
                    boolean canGenerate, boolean canExport) { }

    private BackendSupportAccessPolicy() { }

    static Snapshot resolve(Availability state, String username, String role) {
        boolean guest = "Guest User".equals(username);
        boolean admin = "admin".equals(role);
        boolean enabled = state == Availability.ENABLED;
        boolean preview = state == Availability.DISABLED && admin;
        boolean allowed = enabled || preview;
        boolean registeredAccess = allowed && !guest;
        return new Snapshot(enabled, state != Availability.ABSENT, preview, guest,
                allowed, registeredAccess, registeredAccess, registeredAccess);
    }
}
