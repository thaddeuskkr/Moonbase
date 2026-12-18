package dev.tkkr.moonbase.core.model;

/** PRIVATE is the original persisted value for a hidden password group. */
public enum GroupVisibility {
    PUBLIC("public", true, false),
    PRIVATE("private", false, true),
    LISTED_PASSWORD("password", true, true),
    INVITE_ONLY("invite-only", false, false);

    private final String label;
    private final boolean listed;
    private final boolean password;

    GroupVisibility(String label, boolean listed, boolean password) {
        this.label = label;
        this.listed = listed;
        this.password = password;
    }

    public static GroupVisibility creationMode(String passwordOrFlag) {
        if (passwordOrFlag == null) {
            return PUBLIC;
        }
        return passwordOrFlag.equals("--invite-only") ? INVITE_ONLY : PRIVATE;
    }

    public String description() {
        return switch (this) {
            case PRIVATE -> "password (hidden)";
            case LISTED_PASSWORD -> "password (listed)";
            default -> label;
        };
    }

    public String label() {
        return label;
    }

    public boolean listed() {
        return listed;
    }

    public boolean requiresPassword() {
        return password;
    }
}
