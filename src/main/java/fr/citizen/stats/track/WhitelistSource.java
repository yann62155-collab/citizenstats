package fr.citizen.stats.track;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fr.citizen.stats.CitizenStats;
import fr.citizen.stats.data.PlayerRecord;
import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.ModList;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Qui est actuellement autorisé sur le serveur, en lecture seule :
 * - whitelist de Citizen Discord (config/citizendiscord/whitelist.json) si le mod est installé et sa whitelist active ;
 * - sinon whitelist vanilla (whitelist.json) si elle est activée ;
 * - les OP restent toujours autorisés.
 * Sert aussi à retrouver le compte Discord lié à un pseudo.
 */
public final class WhitelistSource {
    public record Entry(String pseudo, String discordId, long addedAt, String origin) { }

    private static final DateTimeFormatter CD_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final Path CD_DIR = Path.of("config", "citizendiscord");

    private volatile Map<String, Entry> allowed = Map.of();
    private volatile Set<String> allowedUuids = Set.of();
    private volatile Map<String, String> discordByName = Map.of();
    private volatile Map<String, java.util.List<String>> namesByDiscord = Map.of();
    private volatile boolean filtering;
    private volatile String sourceLabel = "aucune";
    private long signature = Long.MIN_VALUE;
    private Method normalizer;
    private boolean normalizerLooked;

    public boolean filtering() { return filtering; }

    public String sourceLabel() { return sourceLabel; }

    public Collection<Entry> entries() { return allowed.values(); }

    /** Même normalisation que Citizen Discord (préfixes console, espaces, majuscules). */
    public String norm(String name) {
        if (name == null) return "";
        if (!normalizerLooked) {
            normalizerLooked = true;
            if (ModList.get().isLoaded("citizendiscord")) {
                try {
                    normalizer = Class.forName("fr.citizen.discord.api.DiscordApi").getMethod("normalize", String.class);
                } catch (Throwable ignored) { }
            }
        }
        if (normalizer != null) {
            try {
                return (String) normalizer.invoke(null, name);
            } catch (Throwable ignored) { }
        }
        String n = name.trim();
        for (String p : new String[]{".", "*", "BE_"}) {
            if (n.regionMatches(true, 0, p, 0, p.length()) && n.length() > p.length()) {
                n = n.substring(p.length());
                break;
            }
        }
        return n.replace(' ', '_').toLowerCase(Locale.ROOT);
    }

    public boolean isWhitelisted(PlayerRecord p) {
        if (!filtering) return true;
        return allowedUuids.contains(p.uuid) || (!p.name.isEmpty() && allowed.containsKey(norm(p.name)));
    }

    public Entry entryOf(PlayerRecord p) { return p.name.isEmpty() ? null : allowed.get(norm(p.name)); }

    /** Tous les comptes Discord liés à un pseudo (whitelist Discord et /pseudo). */
    public java.util.Set<String> allDiscordIds() { return new java.util.HashSet<>(discordByName.values()); }

    /** Pseudos Minecraft (PC, console) liés à un compte Discord. */
    public java.util.List<String> namesOf(String discordId) { return discordId == null ? java.util.List.of() : namesByDiscord.getOrDefault(discordId, java.util.List.of()); }

    public String discordOf(String name) { return name == null || name.isEmpty() ? null : discordByName.get(norm(name)); }

    /** Relit les fichiers s'ils ont changé (appelé chaque minute sur le thread serveur, fichiers de petite taille). */
    public void reload(MinecraftServer server, boolean force) {
        File vanilla = server.getPlayerList().getWhiteList().getFile();
        Path cdWl = CD_DIR.resolve("whitelist.json"), cdCfg = CD_DIR.resolve("config.json"), ops = Path.of("ops.json");
        long sig = mtime(cdWl) * 31 + mtime(cdCfg) * 17 + mtime(ops) * 7 + (vanilla == null ? 0 : vanilla.lastModified())
                + (server.getPlayerList().isUsingWhitelist() ? 1 : 0);
        if (!force && sig == signature) return;
        signature = sig;

        Map<String, Entry> map = new HashMap<>();
        Set<String> uuids = new HashSet<>();
        Map<String, String> discord = new HashMap<>();
        Map<String, java.util.List<String>> pseudos = new HashMap<>();
        boolean cdInstalled = ModList.get().isLoaded("citizendiscord") && Files.exists(cdWl);
        boolean cdActive = cdInstalled && readBool(cdCfg, "whitelist_active", true);
        boolean opsAllowed = !cdInstalled || readBool(cdCfg, "ops_toujours_autorises", true);
        String label;

        if (cdInstalled) {
            JsonObject root = readObject(cdWl);
            if (root != null) {
                if (root.has("joueurs") && root.get("joueurs").isJsonArray()) {
                    for (JsonElement el : root.getAsJsonArray("joueurs")) {
                        if (!el.isJsonObject()) continue;
                        JsonObject o = el.getAsJsonObject();
                        String pseudo = str(o, "pseudo");
                        if (pseudo == null || pseudo.isBlank()) continue;
                        String id = str(o, "discord_id");
                        if (id != null) {
                            discord.put(norm(pseudo), id);
                            pseudos.computeIfAbsent(id, k -> new java.util.ArrayList<>()).add(pseudo);
                        }
                        if (cdActive) map.put(norm(pseudo), new Entry(pseudo, id, parseCd(str(o, "ajoute_le")), "Citizen Discord"));
                    }
                }
                if (root.has("liens_discord") && root.get("liens_discord").isJsonObject()) {
                    for (Map.Entry<String, JsonElement> l : root.getAsJsonObject("liens_discord").entrySet()) {
                        if (!l.getValue().isJsonObject()) continue;
                        for (String k : new String[]{"java", "console"}) {
                            String pseudo = str(l.getValue().getAsJsonObject(), k);
                            if (pseudo != null) {
                                discord.putIfAbsent(norm(pseudo), l.getKey());
                                java.util.List<String> ls = pseudos.computeIfAbsent(l.getKey(), x -> new java.util.ArrayList<>());
                                if (ls.stream().noneMatch(n -> norm(n).equals(norm(pseudo)))) ls.add(pseudo);
                            }
                        }
                    }
                }
            }
        }
        if (cdActive) {
            label = "Citizen Discord";
        } else if (server.getPlayerList().isUsingWhitelist() && vanilla != null && vanilla.exists()) {
            label = "whitelist Minecraft";
            JsonElement root = readElement(vanilla.toPath());
            if (root != null && root.isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray()) {
                    if (!el.isJsonObject()) continue;
                    String name = str(el.getAsJsonObject(), "name"), uuid = str(el.getAsJsonObject(), "uuid");
                    if (uuid != null) uuids.add(uuid);
                    if (name != null) map.put(norm(name), new Entry(name, discord.get(norm(name)), 0, "whitelist Minecraft"));
                }
            }
        } else {
            label = "aucune (serveur ouvert)";
        }
        boolean filter = cdActive || label.equals("whitelist Minecraft");
        if (filter && opsAllowed) {
            JsonElement root = readElement(ops);
            if (root != null && root.isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray()) {
                    if (!el.isJsonObject()) continue;
                    String name = str(el.getAsJsonObject(), "name"), uuid = str(el.getAsJsonObject(), "uuid");
                    if (uuid != null) uuids.add(uuid);
                    if (name != null) map.putIfAbsent(norm(name), new Entry(name, discord.get(norm(name)), 0, "OP"));
                }
            }
        }
        allowed = Map.copyOf(map);
        allowedUuids = Set.copyOf(uuids);
        discordByName = Map.copyOf(discord);
        Map<String, java.util.List<String>> frozen = new HashMap<>();
        pseudos.forEach((k, v) -> frozen.put(k, java.util.List.copyOf(v)));
        namesByDiscord = Map.copyOf(frozen);
        filtering = filter;
        if (!label.equals(sourceLabel) || force) CitizenStats.LOGGER.info("Citizen Stats : whitelist suivie : {} ({} joueur(s))", label, map.size());
        sourceLabel = label;
    }

    private static long mtime(Path p) {
        try {
            return Files.exists(p) ? Files.getLastModifiedTime(p).toMillis() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static JsonElement readElement(Path p) {
        try {
            return Files.exists(p) ? JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static JsonObject readObject(Path p) {
        JsonElement e = readElement(p);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static boolean readBool(Path p, String key, boolean def) {
        JsonObject o = readObject(p);
        try {
            return o != null && o.has(key) ? o.get(key).getAsBoolean() : def;
        } catch (Exception e) {
            return def;
        }
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static long parseCd(String s) {
        if (s == null) return 0;
        try {
            return LocalDateTime.parse(s, CD_DATE).atZone(fr.citizen.stats.Time.ZONE).toInstant().toEpochMilli();
        } catch (Exception e) {
            return 0;
        }
    }
}
