package fr.citizen.stats;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;

/** Toutes les dates du mod sont calculées dans le fuseau Europe/Paris. */
public final class Time {
    private Time() { }

    public static final ZoneId ZONE = ZoneId.of("Europe/Paris");
    public static final Locale FR = Locale.FRANCE;
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZONE);

    public static LocalDate today() { return LocalDate.now(ZONE); }

    public static LocalDate date(long millis) { return Instant.ofEpochMilli(millis).atZone(ZONE).toLocalDate(); }

    public static String dayKey(long millis) { return date(millis).toString(); }

    public static int hour(long millis) { return Instant.ofEpochMilli(millis).atZone(ZONE).getHour(); }

    public static String monthKey(LocalDate d) { return YearMonth.from(d).toString(); }

    public static String monthKey(long millis) { return monthKey(date(millis)); }

    public static String format(long millis) { return millis <= 0 ? "—" : FULL.format(Instant.ofEpochMilli(millis)); }

    public static LocalDate weekStart(LocalDate d) { return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); }

    public static long startOfDay(LocalDate d) { return d.atStartOfDay(ZONE).toInstant().toEpochMilli(); }

    public static String dayName(DayOfWeek d) { return d.getDisplayName(TextStyle.FULL, FR); }

    public static String monthName(YearMonth ym) {
        return ym.getMonth().getDisplayName(TextStyle.FULL, FR) + " " + ym.getYear();
    }

    public static ZonedDateTime now() { return ZonedDateTime.now(ZONE); }

    /** Durée lisible : « 3 j 4 h », « 2 h 15 min », « 12 min ». */
    public static String duration(long millis) {
        if (millis <= 0) return "0 min";
        long min = millis / 60000;
        long d = min / 1440, h = (min % 1440) / 60, m = min % 60;
        if (d > 0) return d + " j " + h + " h";
        if (h > 0) return h + " h " + m + " min";
        return m + " min";
    }
}
