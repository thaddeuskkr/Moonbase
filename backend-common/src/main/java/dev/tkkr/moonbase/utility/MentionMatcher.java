package dev.tkkr.moonbase.utility;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MentionMatcher {
    private static final String NAME_START = "(?i)(?<![A-Za-z0-9_])";
    private static final String NAME_END = "(?![A-Za-z0-9_])";

    private final String prefix;
    private final boolean prefixHasAsciiLetters;
    private final Pattern prefixPattern;

    public MentionMatcher(String prefix) {
        this.prefix = prefix;
        this.prefixHasAsciiLetters = prefix.chars().anyMatch(value -> isAsciiLetter((char) value));
        // A lookahead preserves overlapping prefix positions, such as "@@" in "@@@Alex".
        this.prefixPattern = Pattern.compile(NAME_START + "(?=" + Pattern.quote(prefix) + ")");
    }

    public List<Integer> findNameStarts(String content) {
        if (!prefixHasAsciiLetters && !content.contains(prefix)) {
            return List.of();
        }
        Matcher prefixes = prefixPattern.matcher(content);
        if (!prefixes.find()) {
            return List.of();
        }
        List<Integer> starts = new ArrayList<>();
        do {
            starts.add(prefixes.start() + prefix.length());
        } while (prefixes.find());
        return starts;
    }

    public static boolean matchesName(String content, List<Integer> starts, String username) {
        for (int start : starts) {
            int end = start + username.length();
            if (end <= content.length()
                    && (end == content.length() || !isNameCharacter(content.charAt(end)))
                    && nameEquals(content, start, username)) {
                return true;
            }
        }
        return false;
    }

    public Pattern highlightPattern(String username) {
        return Pattern.compile(NAME_START + Pattern.quote(prefix + username) + NAME_END);
    }

    private static boolean nameEquals(String content, int start, String username) {
        for (int index = 0; index < username.length(); index++) {
            if (asciiLowerCase(content.charAt(start + index)) != asciiLowerCase(username.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNameCharacter(char value) {
        return isAsciiLetter(value) || (value >= '0' && value <= '9') || value == '_';
    }

    private static boolean isAsciiLetter(char value) {
        char lower = asciiLowerCase(value);
        return lower >= 'a' && lower <= 'z';
    }

    private static char asciiLowerCase(char value) {
        return value >= 'A' && value <= 'Z' ? (char) (value + ('a' - 'A')) : value;
    }
}
