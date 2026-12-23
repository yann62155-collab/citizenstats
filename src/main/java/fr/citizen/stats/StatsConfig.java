package fr.citizen.stats;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/** Fichier config/citizenstats.json (rechargeable avec /stats reload). */
public final class StatsConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Path FILE = Paths.get("config", "citizenstats.json");
    private static StatsConfig current = new StatsConfig();

    // --- Site web ---
    public int port = 30014;
    public String bind_address = "0.0.0.0";
    public String public_url = "http://mc312.boxtoplay.com:30014";
    /** Mot de passe de l'espace staff du site (généré au premier démarrage). */
    public String staff_password = "";
    /** Qui peut voir les statistiques globales : "public", "joueurs" ou "staff". */
    public String server_stats_access = "public";
    /** Qui peut voir les classements et les profils publics : "public", "joueurs" ou "staff". */
    public String leaderboards_access = "public";
    /** Niveau de permission vanilla donnant accès au staff (en plus des admins Citizen Admin). */
    public int staff_permission_level = 2;

    // --- Sauvegarde ---
    public int save_interval_minutes = 5;
    /** Nombre de mois d'historique de sessions conservés (fichiers sessions/AAAA-MM.jsonl). */
    public int session_history_months = 12;
    /** Nombre de jours de temps de jeu détaillé gardés par joueur (au-delà : totaux mensuels seulement). */
    public int player_daily_retention_days = 400;
    /** Intervalle de relecture des statistiques vanilla (minutes). */
    public int vanilla_refresh_minutes = 5;

    // --- Activité / absences ---
    /** Un joueur qui revient après au moins ce nombre de jours compte comme « revenu après une longue absence ». */
    public int return_after_days = 14;
    /** Actif : dernière connexion depuis au plus N jours ET au moins M jours actifs sur 7. */
    public int active_max_days_since_last = 2;
    public int active_min_days_in_week = 3;
    /** Peu actif : dernière connexion depuis au plus N jours. */
    public int low_activity_max_days = 7;
    /** Absent depuis plusieurs jours : jusqu'à N jours. Au-delà : inactif. */
    public int absent_max_days = 30;
    /** Un joueur compte comme « actif sur le mois » s'il a joué au moins N jours dans le mois. */
    public int monthly_active_min_days = 4;

    // --- Joueurs à contacter (staff) ---
    /** Un joueur whitelisté absent depuis au moins N jours est proposé au staff pour être contacté sur Discord. */
    public int contact_after_days = 7;
    /** Message proposé au staff ({pseudo} et {jours} sont remplacés). */
    public String contact_message = "Salut {pseudo} ! Ça fait {jours} jours qu'on ne t'a pas vu sur Citizen. Tout va bien ? Le royaume t'attend !";

    // --- Factions et groupes (staff) ---
    /** Groupes dont le responsable ajoute les membres à la main (par pseudo Discord). Les factions de Citizen Factions sont ajoutées toutes seules. */
    public List<String> manual_groups = new ArrayList<>(List.of("Pyromancie", "Luminomancie", "Hématomancie"));

    // --- Tickets d'absence (Discord) ---
    /** Catégorie Discord où s'ouvrent les tickets (créée si elle n'existe pas). */
    public String absence_category = "Absences non justifiées";
    /** Message posté dans le ticket ({mention}, {pseudo}, {jours}, {derniere}). */
    public String absence_message = "{mention} Bonjour {pseudo}, nous ne t'avons pas vu sur Citizen depuis **{jours} jours** (dernière connexion : {derniere}). Merci d'expliquer ici la raison de ton absence. Sans réponse de ta part, ton absence sera considérée comme non justifiée.";

    // --- Absences justifiées (grade Discord) ---
    /** Nom du grade Discord des absences justifiées (créé s'il n'existe pas). C'est le seul rôle que le mod touche. */
    public String absent_role_name = "Absent";
    /** Salon où le joueur clique pour signaler son retour (créé s'il n'existe pas, visible seulement par le grade Absent). */
    public String absent_return_channel = "je-ne-suis-plus-absent";
    /** Après ce nombre de jours, le panel demande au staff de vérifier la date de retour. */
    public int absence_check_days = 14;
    /** Empêche un joueur ayant le grade Absent de se connecter au serveur Minecraft. */
    public boolean absent_blocks_login = true;

    // --- Calendrier et rapports ---
    /** Joueurs uniques pour : rouge, orange, vert clair, vert foncé. */
    public List<Integer> calendar_levels = new ArrayList<>(List.of(1, 3, 6, 10));
    /** Une journée « avec peu de connexions » a au plus N joueurs uniques (et au moins 1). */
    public int low_day_max_players = 2;

    // --- Combat ---
    /** Entités comptées comme boss en plus du tag c:bosses (ex : "iceandfire:fire_dragon"). */
    public List<String> extra_bosses = new ArrayList<>();

    public StatsConfig() { }

    public static StatsConfig get() { return current; }

    public static synchronized StatsConfig load() {
        StatsConfig cfg = null;
        try {
            if (Files.exists(FILE)) cfg = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), StatsConfig.class);
        } catch (Exception e) {
            CitizenStats.LOGGER.error("Citizen Stats : config/citizenstats.json illisible, valeurs par défaut utilisées", e);
        }
        if (cfg == null) cfg = new StatsConfig();
        if (cfg.calendar_levels == null || cfg.calendar_levels.size() != 4) cfg.calendar_levels = new ArrayList<>(List.of(1, 3, 6, 10));
        if (cfg.extra_bosses == null) cfg.extra_bosses = new ArrayList<>();
        if (cfg.contact_after_days < 1) cfg.contact_after_days = 7;
        if (cfg.contact_message == null) cfg.contact_message = "";
        if (cfg.manual_groups == null) cfg.manual_groups = new ArrayList<>();
        if (cfg.absence_category == null || cfg.absence_category.isBlank()) cfg.absence_category = "Absences non justifiées";
        if (cfg.absence_message == null) cfg.absence_message = "";
        if (cfg.absent_role_name == null || cfg.absent_role_name.isBlank()) cfg.absent_role_name = "Absent";
        if (cfg.absent_return_channel == null || cfg.absent_return_channel.isBlank()) cfg.absent_return_channel = "je-ne-suis-plus-absent";
        if (cfg.absence_check_days < 1) cfg.absence_check_days = 14;
        if (cfg.staff_password == null || cfg.staff_password.isBlank()) {
            cfg.staff_password = randomPassword();
            CitizenStats.LOGGER.info("Citizen Stats : mot de passe staff du site généré dans config/citizenstats.json");
        }
        if (cfg.save_interval_minutes < 1) cfg.save_interval_minutes = 1;
        if (cfg.vanilla_refresh_minutes < 1) cfg.vanilla_refresh_minutes = 1;
        if (cfg.public_url != null && cfg.public_url.endsWith("/")) cfg.public_url = cfg.public_url.substring(0, cfg.public_url.length() - 1);
        current = cfg;
        cfg.save();
        return cfg;
    }

    public void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException e) {
            CitizenStats.LOGGER.error("Citizen Stats : impossible d'écrire config/citizenstats.json", e);
        }
    }

    public static String access(String value) {
        if (value == null) return "public";
        String v = value.trim().toLowerCase();
        return v.equals("staff") || v.equals("joueurs") ? v : "public";
    }

    private static String randomPassword() {
        String chars = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }
}
