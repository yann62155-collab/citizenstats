package fr.citizen.stats.api;

import com.google.gson.JsonObject;
import fr.citizen.stats.CitizenStats;
import fr.citizen.stats.data.PlayerRecord;
import fr.citizen.stats.report.Activity;
import fr.citizen.stats.track.Tracker;
import fr.citizen.stats.track.VanillaStats;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * Point d'entrée facultatif pour les autres mods Citizen (guildes, factions, métiers, économie, quêtes...).
 * Aucun mod n'est requis : un mod qui veut ajouter des informations au profil public d'un joueur
 * enregistre une section, CitizenStats l'affiche sur le site.
 */
public final class CitizenStatsApi {
    private CitizenStatsApi() { }

    private record Section(String title, Function<UUID, Map<String, String>> provider) { }

    private static final List<Section> SECTIONS = new CopyOnWriteArrayList<>();

    /**
     * Ajoute une section au profil public des joueurs.
     * Le fournisseur est appelé depuis le thread du site web : il doit être rapide et sans effet de bord.
     * Il renvoie des paires « libellé → valeur » (ou une map vide pour ne rien afficher).
     */
    public static void registerProfileSection(String title, Function<UUID, Map<String, String>> provider) {
        SECTIONS.add(new Section(title, provider));
    }

    public static List<JsonObject> sections(UUID uuid) {
        List<JsonObject> out = new ArrayList<>();
        for (Section s : SECTIONS) {
            try {
                Map<String, String> values = s.provider().apply(uuid);
                if (values == null || values.isEmpty()) continue;
                JsonObject o = new JsonObject();
                o.addProperty("title", s.title());
                JsonObject v = new JsonObject();
                new LinkedHashMap<>(values).forEach(v::addProperty);
                o.add("values", v);
                out.add(o);
            } catch (Exception e) {
                CitizenStats.LOGGER.debug("Citizen Stats : section « {} » en erreur", s.title(), e);
            }
        }
        return out;
    }

    /** Temps de jeu total connu (statistiques Minecraft), en millisecondes, ou -1 si inconnu. */
    public static long totalPlayTimeMs(UUID uuid) {
        Tracker t = CitizenStats.tracker();
        if (t == null) return -1;
        VanillaStats v = t.vanilla().get(uuid.toString());
        return v == null ? -1 : v.playMs();
    }

    /** Statut d'activité informatif (« Actif », « Peu actif »...), ou null si joueur inconnu. */
    public static String activityStatus(UUID uuid) {
        Tracker t = CitizenStats.tracker();
        if (t == null) return null;
        t.store().lock.readLock().lock();
        try {
            PlayerRecord p = t.store().player(uuid.toString());
            return p == null ? null : Activity.of(p, t.store().server.trackingStart).status.label;
        } finally {
            t.store().lock.readLock().unlock();
        }
    }

    /** Dernière activité connue (ms), 0 si jamais vu. */
    public static long lastSeen(UUID uuid) {
        Tracker t = CitizenStats.tracker();
        if (t == null) return 0;
        t.store().lock.readLock().lock();
        try {
            PlayerRecord p = t.store().player(uuid.toString());
            return p == null ? 0 : p.lastSeen;
        } finally {
            t.store().lock.readLock().unlock();
        }
    }
}
