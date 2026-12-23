package fr.citizen.stats.track;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fr.citizen.stats.CitizenStats;
import net.neoforged.fml.ModList;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Annuaire des membres du serveur Discord (pseudo, nom affiché, surnom), en lecture seule.
 * Utilise le bot déjà configuré dans Citizen Discord (config/citizendiscord/config.json) : aucun réglage en plus.
 * Sert à afficher les pseudos Discord et à retrouver un membre à partir de son pseudo Discord.
 */
public final class DiscordDirectory {
    public record Member(String id, String username, String globalName, String nick, java.util.Set<String> roles) {
        public String display() {
            String best = nick != null ? nick : globalName != null ? globalName : username;
            return best == null ? id : best;
        }
    }

    private static final String API = "https://discord.com/api/v10";
    private static final Path CONFIG = Path.of("config", "citizendiscord", "config.json");
    private static final long REFRESH_MS = 5 * 60_000L;

    private volatile Map<String, Member> byId = Map.of();
    private volatile Map<String, String> idByName = Map.of();
    private volatile long lastRefresh;
    private volatile String lastError = "";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public Member member(String id) { return id == null ? null : byId.get(id); }

    public int size() { return byId.size(); }

    public java.util.Collection<Member> members() { return byId.values(); }

    /** Vrai si la dernière lecture de la liste des membres a réussi. */
    public boolean loaded() { return !byId.isEmpty() && lastError.isEmpty(); }

    public String lastError() { return lastError; }

    /** Retrouve un membre par pseudo Discord, nom affiché, surnom, mention ou identifiant. */
    public String findId(String query) {
        if (query == null) return null;
        String q = query.trim();
        if (q.startsWith("<@") && q.endsWith(">")) q = q.substring(2, q.length() - 1).replace("!", "");
        if (q.startsWith("@")) q = q.substring(1);
        if (q.matches("\\d{15,21}")) return q;
        return idByName.get(q.toLowerCase(Locale.ROOT));
    }

    /** Erreur renvoyée par l'API Discord. */
    public static final class DiscordException extends Exception {
        public final int status;

        public DiscordException(int status, String msg) {
            super(msg);
            this.status = status;
        }
    }

    /** {jeton du bot, identifiant du serveur Discord} lus dans la config de Citizen Discord, ou null. */
    public String[] credentials() {
        if (!ModList.get().isLoaded("citizendiscord") || !Files.exists(CONFIG)) return null;
        try {
            JsonObject cfg = JsonParser.parseString(Files.readString(CONFIG, StandardCharsets.UTF_8)).getAsJsonObject();
            String token = cfg.has("token_bot") ? cfg.get("token_bot").getAsString().trim() : "";
            String guild = cfg.has("id_serveur_discord") ? cfg.get("id_serveur_discord").getAsString().trim() : "";
            return token.isEmpty() || guild.isEmpty() ? null : new String[]{token, guild};
        } catch (Exception e) {
            return null;
        }
    }

    /** Appel à l'API Discord avec le bot de Citizen Discord (bloquant, hors du thread serveur). */
    public JsonElement rest(String method, String path, JsonElement body) throws DiscordException {
        String[] c = credentials();
        if (c == null) throw new DiscordException(0, "Bot Discord non configuré dans Citizen Discord");
        try {
            for (int attempt = 0; attempt < 3; attempt++) {
                HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(API + path))
                        .header("Authorization", "Bot " + c[0])
                        .header("User-Agent", "DiscordBot (https://github.com/yann62155-collab, 1.0) CitizenStats")
                        .timeout(Duration.ofSeconds(20));
                if (body != null) b.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
                else b.method(method, HttpRequest.BodyPublishers.noBody());
                HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (res.statusCode() == 429) {
                    Thread.sleep(2500);
                    continue;
                }
                if (res.statusCode() >= 300) throw new DiscordException(res.statusCode(), res.body());
                return res.body() == null || res.body().isBlank() ? null : JsonParser.parseString(res.body());
            }
            throw new DiscordException(429, "Discord limite les requêtes, réessaie dans un instant");
        } catch (DiscordException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DiscordException(0, "interrompu");
        } catch (Exception e) {
            throw new DiscordException(0, "connexion à Discord impossible");
        }
    }

    public boolean due() { return System.currentTimeMillis() - lastRefresh >= REFRESH_MS; }

    /** Relecture complète de la liste des membres (bloquant : à appeler hors du thread serveur). */
    public void refresh() {
        lastRefresh = System.currentTimeMillis();
        if (!ModList.get().isLoaded("citizendiscord") || !Files.exists(CONFIG)) return;
        String token, guild;
        try {
            JsonObject cfg = JsonParser.parseString(Files.readString(CONFIG, StandardCharsets.UTF_8)).getAsJsonObject();
            token = cfg.has("token_bot") ? cfg.get("token_bot").getAsString().trim() : "";
            guild = cfg.has("id_serveur_discord") ? cfg.get("id_serveur_discord").getAsString().trim() : "";
        } catch (Exception e) {
            lastError = "configuration de Citizen Discord illisible";
            return;
        }
        if (token.isEmpty() || guild.isEmpty()) {
            lastError = "bot Discord non configuré";
            return;
        }
        Map<String, Member> ids = new HashMap<>();
        Map<String, String> names = new HashMap<>();
        String after = "0";
        try {
            for (int page = 0; page < 50; page++) {
                HttpRequest req = HttpRequest.newBuilder(URI.create(API + "/guilds/" + guild + "/members?limit=1000&after=" + after))
                        .header("Authorization", "Bot " + token)
                        .header("User-Agent", "DiscordBot (https://github.com/yann62155-collab, 1.0) CitizenStats")
                        .timeout(Duration.ofSeconds(20)).GET().build();
                HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (res.statusCode() == 429) {
                    Thread.sleep(3000);
                    page--;
                    continue;
                }
                if (res.statusCode() != 200) {
                    lastError = "Discord a répondu " + res.statusCode();
                    CitizenStats.LOGGER.warn("Citizen Stats : liste des membres Discord indisponible (code {})", res.statusCode());
                    return;
                }
                JsonArray arr = JsonParser.parseString(res.body()).getAsJsonArray();
                for (JsonElement el : arr) {
                    JsonObject m = el.getAsJsonObject();
                    JsonObject u = m.getAsJsonObject("user");
                    if (u == null || (u.has("bot") && u.get("bot").getAsBoolean())) continue;
                    String id = str(u, "id");
                    java.util.Set<String> roles = new java.util.HashSet<>();
                    if (m.has("roles") && m.get("roles").isJsonArray()) for (JsonElement r : m.getAsJsonArray("roles")) roles.add(r.getAsString());
                    Member mem = new Member(id, str(u, "username"), str(u, "global_name"), str(m, "nick"), java.util.Set.copyOf(roles));
                    ids.put(id, mem);
                    for (String n : new String[]{mem.username(), mem.globalName(), mem.nick()}) {
                        if (n != null && !n.isBlank()) names.putIfAbsent(n.trim().toLowerCase(Locale.ROOT), id);
                    }
                    after = id;
                }
                if (arr.size() < 1000) break;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (Exception e) {
            lastError = "connexion à Discord impossible";
            CitizenStats.LOGGER.warn("Citizen Stats : liste des membres Discord indisponible ({})", e.getMessage());
            return;
        }
        byId = Map.copyOf(ids);
        idByName = Map.copyOf(names);
        lastError = "";
        CitizenStats.LOGGER.info("Citizen Stats : {} membre(s) Discord chargés", ids.size());
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }
}
