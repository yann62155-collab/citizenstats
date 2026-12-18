package fr.citizen.stats.data;

import java.util.TreeMap;

/** Profil statistique d'un joueur, identifié par son UUID. */
public final class PlayerRecord {
    public String uuid = "";
    public String name = "";
    /** Première connexion vue par le mod (0 = jamais vue depuis l'installation). */
    public long firstSeen;
    public long lastLogin;
    public long lastLogout;
    /** Dernière activité connue (connexion, présence ou déconnexion). */
    public long lastSeen;
    /** Dates retrouvées dans les fichiers de Minecraft pour un joueur antérieur au mod (et non vues en direct). */
    public boolean firstSeenEstimated;
    public boolean lastSeenEstimated;
    /** Joueur connu avant l'installation du mod (whitelist ou statistiques vanilla existantes). */
    public boolean preexisting;
    /** Origine de l'entrée : "connexion", "whitelist" ou "statistiques". */
    public String source = "connexion";
    /** Date d'ajout dans CitizenStats. */
    public long trackedSince;
    public int connections;
    /** Temps de jeu mesuré par CitizenStats depuis son installation. */
    public long trackedPlayMs;
    /** Temps de jeu par jour (AAAA-MM-JJ → ms), conservé player_daily_retention_days jours. */
    public TreeMap<String, Long> daily = new TreeMap<>();
    /** Temps de jeu par mois (AAAA-MM → ms), conservé sans limite. */
    public TreeMap<String, Long> monthly = new TreeMap<>();
    /** Temps passé dans chaque dimension (id → ms). */
    public TreeMap<String, Long> dimensions = new TreeMap<>();
    public int bossKills;
    /** Lien personnel vers l'espace joueur du site. */
    public String token = "";

    public transient boolean online;
    public transient long sessionStart;
    public transient long lastCredit;

    public PlayerRecord() { }

    public void fix() {
        if (daily == null) daily = new TreeMap<>();
        if (monthly == null) monthly = new TreeMap<>();
        if (dimensions == null) dimensions = new TreeMap<>();
        if (name == null) name = "";
        if (token == null) token = "";
        if (source == null) source = "connexion";
    }

    public long daily(String day) { return daily.getOrDefault(day, 0L); }
}
