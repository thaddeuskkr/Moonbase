package dev.tkkr.moonbase.utility;

/** Keep wire and display limits in UTF-16 units without cutting a supplementary character in half. */
public final class TextLimit {
    private TextLimit() {}

    public static String prefix(String text, int limit) {
        int end = Math.min(limit, text.length());
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return text.substring(0, end);
    }

    public static String ellipsize(String text, int limit) {
        return text.length() <= limit ? text : prefix(text, limit - 1) + "…";
    }
}
