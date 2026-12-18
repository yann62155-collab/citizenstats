package fr.citizen.stats.report;

import fr.citizen.stats.StatsConfig;
import fr.citizen.stats.Time;
import fr.citizen.stats.data.PlayerRecord;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;

/** Indicateurs d'activité et d'absence d'un joueur (informatifs, aucune sanction). */
public final class Activity {
    public enum Status {
        ACTIF("Actif", "actif"),
        PEU_ACTIF("Peu actif", "peu"),
        ABSENT("Absent depuis plusieurs jours", "absent"),
        INACTIF("Inactif", "inactif"),
        JAMAIS("Aucune connexion depuis l'installation", "jamais");

        public final String label;
        public final String css;

        Status(String label, String css) {
            this.label = label;
            this.css = css;
        }
    }

    public Status status;
    public int activeDays7;
    public int activeDays30;
    public int inactiveDays30;
    /** Jours réellement observés dans la fenêtre de 30 jours (le suivi peut être plus récent). */
    public int window30;
    public long play7;
    public long play30;
    public long playThisWeek;
    public long playThisMonth;
    /** -1 si jamais vu. */
    public long daysSinceLast = -1;
    public long msSinceLast = -1;
    public int daysWithoutConnectionSinceTracking;
    public double avgHoursPerWeek;
    public double avgHoursPerMonth;
    public int activeDaysTotal;

    public static Activity of(PlayerRecord p, long trackingStart) {
        StatsConfig cfg = StatsConfig.get();
        Activity a = new Activity();
        LocalDate today = Time.today();
        LocalDate trackStart = Time.date(trackingStart);
        long now = System.currentTimeMillis();

        for (int i = 0; i < 30; i++) {
            LocalDate d = today.minusDays(i);
            if (d.isBefore(trackStart)) break;
            a.window30++;
            long ms = p.daily(d.toString());
            if (ms > 0) {
                a.activeDays30++;
                a.play30 += ms;
                if (i < 7) {
                    a.activeDays7++;
                    a.play7 += ms;
                }
            }
        }
        a.inactiveDays30 = a.window30 - a.activeDays30;

        LocalDate ws = Time.weekStart(today);
        for (LocalDate d = ws; !d.isAfter(today); d = d.plusDays(1)) a.playThisWeek += p.daily(d.toString());
        a.playThisMonth = p.monthly.getOrDefault(Time.monthKey(today), 0L);

        for (var e : p.daily.entrySet()) if (e.getValue() > 0) a.activeDaysTotal++;
        LocalDate from = Time.date(Math.max(p.trackedSince, trackingStart));
        long observedDays = ChronoUnit.DAYS.between(from, today) + 1;
        long retention = Math.max(31, cfg.player_daily_retention_days);
        a.daysWithoutConnectionSinceTracking = (int) Math.max(0, Math.min(observedDays, retention) - a.activeDaysTotal);

        // Moyennes sur la période réellement suivie (4 dernières semaines maximum / 12 derniers mois maximum).
        int weekDays = Math.min(28, (int) observedDays);
        long playWeeks = 0;
        for (int i = 0; i < weekDays; i++) playWeeks += p.daily(today.minusDays(i).toString());
        a.avgHoursPerWeek = weekDays <= 0 ? 0 : (playWeeks / 3_600_000.0) / (weekDays / 7.0);
        YearMonth cur = YearMonth.from(today);
        YearMonth firstMonth = YearMonth.from(from);
        int months = 0;
        long playMonths = 0;
        for (YearMonth ym = cur; !ym.isBefore(firstMonth) && months < 12; ym = ym.minusMonths(1), months++) {
            playMonths += p.monthly.getOrDefault(ym.toString(), 0L);
        }
        a.avgHoursPerMonth = months <= 0 ? 0 : (playMonths / 3_600_000.0) / months;

        if (p.online) {
            a.daysSinceLast = 0;
            a.msSinceLast = 0;
        } else if (p.lastSeen > 0) {
            a.msSinceLast = Math.max(0, now - p.lastSeen);
            a.daysSinceLast = ChronoUnit.DAYS.between(Time.date(p.lastSeen), today);
        }

        if (p.online || (a.daysSinceLast >= 0 && a.daysSinceLast <= cfg.active_max_days_since_last && a.activeDays7 >= cfg.active_min_days_in_week)) {
            a.status = Status.ACTIF;
        } else if (a.daysSinceLast < 0) {
            a.status = Status.JAMAIS;
        } else if (a.daysSinceLast <= cfg.low_activity_max_days) {
            a.status = Status.PEU_ACTIF;
        } else if (a.daysSinceLast <= cfg.absent_max_days) {
            a.status = Status.ABSENT;
        } else {
            a.status = Status.INACTIF;
        }
        return a;
    }
}
