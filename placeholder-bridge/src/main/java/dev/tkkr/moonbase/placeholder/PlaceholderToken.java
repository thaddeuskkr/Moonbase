package dev.tkkr.moonbase.placeholder;

import java.util.Locale;
import java.util.regex.Pattern;

public record PlaceholderToken(Provider provider, String text, String name, String argument) {
    public enum Provider { PAPI, FABRIC, MINI }

    public static final int MAX_LENGTH = 160;
    private static final Pattern TOKENS = Pattern.compile(
            "(?<!\\\\)(?:%([a-z0-9_.-]+:[a-z0-9_./-]+)(?: ([^%<>\\r\\n]+))?%"
                    + "|%([a-z0-9.-]+_[^%<>\\r\\n]+)%"
                    + "|<([a-z0-9-]+_[a-z0-9_-]+)(?::([^<>\\r\\n]*))?>)",
            Pattern.CASE_INSENSITIVE);

    public static Pattern pattern() {
        return TOKENS;
    }

    public static PlaceholderToken parse(String text) {
        if (text.length() > MAX_LENGTH || text.indexOf('\0') >= 0) {
            return null;
        }
        var matcher = TOKENS.matcher(text);
        if (!matcher.matches()) {
            return null;
        }
        if (matcher.group(1) != null) {
            return new PlaceholderToken(Provider.FABRIC, text, matcher.group(1), matcher.group(2));
        }
        if (matcher.group(3) != null) {
            return new PlaceholderToken(Provider.PAPI, text, matcher.group(3), null);
        }
        return new PlaceholderToken(Provider.MINI, text, matcher.group(4), matcher.group(5));
    }

    public String permissionName() {
        if (provider == Provider.FABRIC) {
            // Keep Minecraft's namespace delimiter distinct from dots inside a resource location.
            int separator = name.indexOf(':');
            return permissionPart(name.substring(0, separator)) + "."
                    + permissionPart(name.substring(separator + 1));
        }
        return permissionPart(name);
    }

    private static String permissionPart(String name) {
        StringBuilder key = new StringBuilder();
        for (char value : name.toLowerCase(Locale.ROOT).toCharArray()) {
            if (value >= 'a' && value <= 'z' || value >= '0' && value <= '9'
                    || value == '_' || value == '-') {
                key.append(value);
            } else {
                key.append('~').append(Integer.toHexString(value)).append('~');
            }
        }
        return key.toString();
    }
}
