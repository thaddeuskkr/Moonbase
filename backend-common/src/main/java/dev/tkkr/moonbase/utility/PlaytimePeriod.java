package dev.tkkr.moonbase.utility;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Map;

/** UTC calendar windows, kept separate from lifetime server totals. */
public enum PlaytimePeriod {
    TODAY("-today", "Today"), WEEK("-week", "This week"), MONTH("-month", "This month");

    public final String filter;
    public final String label;

    PlaytimePeriod(String filter, String label) {
        this.filter = filter;
        this.label = label;
    }

    public static PlaytimePeriod of(String filter) {
        for (var period : values()) {
            if (period.filter.equalsIgnoreCase(filter)) {
                return period;
            }
        }
        return null;
    }

    public String start(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        return (switch (this) {
            case TODAY -> today;
            case WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> today.withDayOfMonth(1);
        }).toString();
    }

    public Window window(Instant now) {
        return new Window(start(now), TODAY.start(now));
    }

    public long millis(Map<String, Long> days, Instant now) {
        return window(now).millis(days);
    }

    /** Resolve the inclusive bounds once for all players and SQL queries on a page. */
    public record Window(String start, String end) {
        public long millis(Map<String, Long> days) {
            if (start.equals(end)) return days.getOrDefault(start, 0L);
            long total = 0;
            for (var day : days.entrySet()) {
                if (day.getKey().compareTo(start) >= 0 && day.getKey().compareTo(end) <= 0) {
                    total += day.getValue();
                }
            }
            return total;
        }
    }

    /** Calendar months need at most 31 UTC dates, including today. */
    public static String oldestDay(Instant now) {
        return LocalDate.ofInstant(now, ZoneOffset.UTC).minusDays(30).toString();
    }

    /** Round the endpoints once so consecutive checkpoints add up to the whole session. */
    public static long elapsed(Instant from, Instant until) {
        return Math.max(0, until.toEpochMilli() - from.toEpochMilli());
    }

    public static void add(Map<String, Long> days, Instant from, Instant until) {
        Instant oldest = until.truncatedTo(ChronoUnit.DAYS).minus(30, ChronoUnit.DAYS);
        if (from.isBefore(oldest)) from = oldest;
        while (from.isBefore(until)) {
            LocalDate day = LocalDate.ofInstant(from, ZoneOffset.UTC);
            Instant midnight = day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
            Instant end = until.isBefore(midnight) ? until : midnight;
            days.merge(day.toString(), elapsed(from, end), Long::sum);
            from = end;
        }
    }
}
