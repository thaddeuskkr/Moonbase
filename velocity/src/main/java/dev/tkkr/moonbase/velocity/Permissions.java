package dev.tkkr.apolune.velocity;

import java.util.Locale;

public final class Permissions {
    public static final String BYPASS_CHAT_CLEAR = "apolune.bypass.chat_clear";
    public static final String CHANNEL_OTHERS = "apolune.command.channel.others";
    public static final String SOCIAL_SPY_DEFAULT = "apolune.socialspy.default";
    public static final String BYPASS_RATE_LIMIT = "apolune.bypass.ratelimit";
    public static final String BYPASS_LINKS = "apolune.bypass.links";
    public static final String BYPASS_PRIVATE_GROUPS = "apolune.bypass.private_groups";
    public static final String BYPASS_GROUP_JOIN_NOTIFICATIONS =
            "apolune.bypass.group_join_notifications";
    public static final String BYPASS_GLOBAL_PLAYER_NOTIFICATIONS =
            "apolune.bypass.global_player_notifications";
    public static final String BYPASS_CHANNEL_RESTRICTIONS = "apolune.bypass.channel_restrictions";
    public static final String ALL_EXTERNAL_PLACEHOLDERS = "apolune.placeholder.*";

    private Permissions() {
    }

    public static String command(String command) {
        return "apolune.command." + normalize(command);
    }

    public static String channelSend(String channel) {
        return "apolune.channel." + normalize(channel) + ".send";
    }

    public static String channelReceive(String channel) {
        return "apolune.channel." + normalize(channel) + ".receive";
    }

    public static String format(String format) {
        return "apolune.format." + normalize(format);
    }

    public static String externalPlaceholder(String provider, String key) {
        return "apolune.placeholder." + provider + "." + key;
    }

    private static String normalize(String value) {
        return value.toLowerCase(Locale.ROOT).replace('-', '_');
    }
}
