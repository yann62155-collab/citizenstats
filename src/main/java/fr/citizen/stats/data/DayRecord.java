package fr.citizen.stats.data;

import java.util.TreeSet;

/** Fréquentation d'une journée (fuseau Europe/Paris). */
public final class DayRecord {
    public String date = "";
    /** UUID des joueurs connectés au moins une fois ce jour-là. */
    public TreeSet<String> players = new TreeSet<>();
    public int connections;
    public int disconnections;
    /** Joueurs connectés pour la toute première fois (hors joueurs connus avant le mod). */
    public int newPlayers;
    /** Joueurs revenus après une longue absence. */
    public int returns;
    public long playMs;
    /** Minutes pendant lesquelles le serveur était en ligne (mesurées chaque minute). */
    public int uptimeMinutes;
    public int maxConcurrent;
    public int[] hourUptime = new int[24];
    /** Somme des joueurs connectés mesurés chaque minute, par heure (joueurs × minutes). */
    public long[] hourPlayerMinutes = new long[24];
    public int[] hourMax = new int[24];
    public int[] hourConnections = new int[24];

    public DayRecord() { }

    public DayRecord(String date) { this.date = date; }

    public void fix() {
        if (players == null) players = new TreeSet<>();
        if (hourUptime == null || hourUptime.length != 24) hourUptime = new int[24];
        if (hourPlayerMinutes == null || hourPlayerMinutes.length != 24) hourPlayerMinutes = new long[24];
        if (hourMax == null || hourMax.length != 24) hourMax = new int[24];
        if (hourConnections == null || hourConnections.length != 24) hourConnections = new int[24];
    }

    public boolean online() { return uptimeMinutes > 0; }

    public long playerMinutes() {
        long s = 0;
        for (long v : hourPlayerMinutes) s += v;
        return s;
    }

    /** Moyenne de joueurs connectés pendant que le serveur était en ligne. */
    public double averageConcurrent() { return uptimeMinutes <= 0 ? 0 : (double) playerMinutes() / uptimeMinutes; }

    /** Heure avec le plus de joueurs × minutes, ou -1 si personne. */
    public int peakHour() {
        int best = -1;
        long max = 0;
        for (int h = 0; h < 24; h++) if (hourPlayerMinutes[h] > max) { max = hourPlayerMinutes[h]; best = h; }
        return best;
    }
}
