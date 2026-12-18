package dev.tkkr.moonbase.velocity;

import java.util.Locale;

public final class Permissions {
    public static final String BYPASS_CHAT_CLEAR = "moonbase.bypass.chat_clear";
    public static final String CHANNEL_ALL = "moonbase.command.channel.all";
    public static final String CHANNEL_OTHERS = "moonbase.command.channel.others";
    public static final String SOCIAL_SPY_DEFAULT = "moonbase.socialspy.default";
    public static final String BYPASS_RATE_LIMIT = "moonbase.bypass.ratelimit";
    public static final String BYPASS_LINKS = "moonbase.bypass.links";
    public static final String BYPASS_PRIVATE_GROUPS = "moonbase.bypass.private_groups";
    public static final String BYPASS_GROUP_JOIN_NOTIFICATIONS =
            "moonbase.bypass.group_join_notifications";
    public static final String BYPASS_GLOBAL_PLAYER_NOTIFICATIONS =
            "moonbase.bypass.global_player_notifications";
    public static final String BYPASS_CHANNEL_RESTRICTIONS = "moonbase.bypass.channel_restrictions";
    public static final String ALL_EXTERNAL_PLACEHOLDERS = "moonbase.placeholder.*";

    private Permissions() {
    }

    public static String command(String command) {
        return "moonbase.command." + normalize(command);
    }

    public static String channelSend(String channel) {
        return "moonbase.channel." + normalize(channel) + ".send";
    }

    public static String channelReceive(String channel) {
        return "moonbase.channel." + normalize(channel) + ".receive";
    }

    public static String format(String format) {
        return "moonbase.format." + normalize(format);
    }

    public static String externalPlaceholder(String provider, String key) {
        return "moonbase.placeholder." + provider + "." + key;
    }

    private static String normalize(String value) {
        return value.toLowerCase(Locale.ROOT).replace('-', '_');
    }
}
