package fr.citizen.stats.web;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import fr.citizen.stats.CitizenStats;
import fr.citizen.stats.StatsConfig;
import fr.citizen.stats.Time;
import fr.citizen.stats.data.PlayerRecord;
import fr.citizen.stats.data.StatsStore;
import fr.citizen.stats.report.Reports;
import fr.citizen.stats.track.VanillaStatsCache;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/** Tableau de bord web (port 30014 par défaut). Lecture seule : le site ne modifie jamais rien sur le serveur. */
public final class WebServer {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int PUBLIC = 0, PLAYER = 1, STAFF = 2;
    private static final long STAFF_SESSION_MS = 2 * 3_600_000L;
    private static final long STAFF_LINK_MS = 10 * 60_000L;

    private final StatsStore store;
    private final Reports reports;
    private final fr.citizen.stats.track.DiscordTickets tickets;
    private final fr.citizen.stats.track.AbsenceManager absences;
    private HttpServer http;
    private ExecutorService pool;
    private final Map<String, byte[]> assets = new HashMap<>();
    private final Map<String, Long> staffSessions = new ConcurrentHashMap<>();
    private final Map<String, Long> staffLinks = new ConcurrentHashMap<>();
    private final Map<String, int[]> failures = new ConcurrentHashMap<>();
    private final Map<String, Long> lockedUntil = new ConcurrentHashMap<>();

    public WebServer(StatsStore store, VanillaStatsCache vanilla, fr.citizen.stats.track.Tracker tracker) {
        this.store = store;
        this.reports = new Reports(store, vanilla, tracker.whitelist(), tracker.factions(), tracker.directory());
        this.tickets = tracker.tickets();
        this.absences = tracker.absences();
    }

    public void start() {
        for (String f : new String[]{"index.html", "app.js", "style.css"}) assets.put(f, loadAsset(f));
        StatsConfig cfg = StatsConfig.get();
        try {
            http = HttpServer.create(new InetSocketAddress(cfg.bind_address, cfg.port), 32);
        } catch (IOException e) {
            CitizenStats.LOGGER.error("Citizen Stats : impossible d'ouvrir le site sur le port {} ({}). Le suivi des statistiques continue.", cfg.port, e.getMessage());
            return;
        }
        pool = Executors.newFixedThreadPool(3, r -> {
            Thread t = new Thread(r, "CitizenStats-Web");
            t.setDaemon(true);
            return t;
        });
        http.setExecutor(pool);
        http.createContext("/", this::handle);
        http.start();
        CitizenStats.LOGGER.info("Citizen Stats : site des statistiques ouvert sur le port {} ({})", cfg.port, cfg.public_url);
    }

    public void stop() {
        if (http != null) http.stop(0);
        if (pool != null) pool.shutdownNow();
        http = null;
    }

    private static byte[] loadAsset(String name) {
        String path = "/web/" + name;
        try (InputStream in = open(path)) {
            if (in != null) return in.readAllBytes();
        } catch (IOException ignored) { }
        CitizenStats.LOGGER.error("Citizen Stats : ressource {} introuvable dans le jar", path);
        return ("Ressource manquante : " + name).getBytes(StandardCharsets.UTF_8);
    }

    private static InputStream open(String path) {
        InputStream in = WebServer.class.getResourceAsStream(path);
        if (in == null) in = WebServer.class.getClassLoader().getResourceAsStream(path.substring(1));
        if (in == null) {
            ClassLoader ctx = Thread.currentThread().getContextClassLoader();
            if (ctx != null) in = ctx.getResourceAsStream(path.substring(1));
        }
        return in;
    }

    // ------------------------------------------------------------------ liens

    /** Lien à usage unique (10 minutes) vers l'espace staff, donné par /stats admin. */
    public String createStaffLink() {
        String key = StatsStore.newToken();
        staffLinks.put(key, System.currentTimeMillis() + STAFF_LINK_MS);
        return StatsConfig.get().public_url + "/staff?k=" + key;
    }

    // ------------------------------------------------------------------ routage

    private void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            Map<String, String> q = query(ex.getRequestURI().getRawQuery());
            switch (path) {
                case "/", "/index.html" -> sendAsset(ex, "index.html", "text/html; charset=utf-8");
                case "/app.js" -> sendAsset(ex, "app.js", "application/javascript; charset=utf-8");
                case "/style.css" -> sendAsset(ex, "style.css", "text/css; charset=utf-8");
                case "/moi" -> playerLink(ex, q.get("t"));
                case "/staff" -> staffLink(ex, q.get("k"));
                default -> {
                    if (path.startsWith("/api/")) api(ex, path.substring(5), q);
                    else sendJson(ex, 404, error("Page introuvable"));
                }
            }
        } catch (Exception e) {
            CitizenStats.LOGGER.error("Citizen Stats : erreur du site", e);
            try {
                sendJson(ex, 500, error("Erreur interne"));
            } catch (Exception ignored) { }
        } finally {
            ex.close();
        }
    }

    private void api(HttpExchange ex, String route, Map<String, String> q) throws IOException {
        int level = level(ex);
        StatsConfig cfg = StatsConfig.get();
        int serverLevel = required(cfg.server_stats_access), boardLevel = required(cfg.leaderboards_access);
        if (ex.getRequestMethod().equals("POST")) {
            switch (route) {
                case "login" -> login(ex);
                case "logout" -> {
                    String sid = cookie(ex, "cs_staff");
                    if (sid != null) staffSessions.remove(sid);
                    ex.getResponseHeaders().add("Set-Cookie", "cs_staff=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax");
                    ex.getResponseHeaders().add("Set-Cookie", "cs_joueur=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax");
                    sendJson(ex, 200, new JsonObject());
                }
                case "staff/contact" -> {
                    if (level < STAFF) {
                        sendJson(ex, 403, error("Réservé au staff."));
                        return;
                    }
                    contact(ex);
                }
                case "staff/absence" -> {
                    if (level < STAFF) {
                        sendJson(ex, 403, error("Réservé au staff."));
                        return;
                    }
                    absence(ex);
                }
                case "staff/justify" -> {
                    if (level < STAFF) {
                        sendJson(ex, 403, error("Réservé au staff."));
                        return;
                    }
                    justify(ex);
                }
                case "staff/group" -> {
                    if (level < STAFF) {
                        sendJson(ex, 403, error("Réservé au staff."));
                        return;
                    }
                    group(ex);
                }
                default -> sendJson(ex, 404, error("Action inconnue"));
            }
            return;
        }
        switch (route) {
            case "session" -> {
                JsonObject o = new JsonObject();
                o.addProperty("level", level == STAFF ? "staff" : level == PLAYER ? "joueur" : "public");
                PlayerRecord me = playerFromCookie(ex);
                if (me != null) o.addProperty("name", me.name);
                o.addProperty("serverAccess", level >= serverLevel);
                o.addProperty("boardsAccess", level >= boardLevel);
                o.addProperty("serverRequired", cfg.server_stats_access);
                o.addProperty("boardsRequired", cfg.leaderboards_access);
                read(ex, () -> {
                    o.add("meta", reports.meta());
                    return o;
                });
            }
            case "overview" -> gated(ex, level, serverLevel, reports::overview);
            case "calendar" -> gated(ex, level, serverLevel, () -> reports.calendar(month(q.get("mois"))));
            case "day" -> gated(ex, level, serverLevel, () -> reports.day(date(q.get("date")), level == STAFF));
            case "week" -> gated(ex, level, serverLevel, () -> reports.week(date(q.get("date"))));
            case "month" -> gated(ex, level, serverLevel, () -> reports.month(month(q.get("mois"))));
            case "compare" -> gated(ex, level, serverLevel, () -> reports.compare(month(q.get("a")), month(q.get("b"))));
            case "year" -> gated(ex, level, serverLevel, () -> reports.year(year(q.get("annee"))));
            case "hours" -> gated(ex, level, serverLevel, () -> reports.hours(q.getOrDefault("periode", "mois"), date(q.get("date"))));
            case "leaderboards" -> gated(ex, level, boardLevel, () -> reports.leaderboards(q.containsKey("mois") ? month(q.get("mois")) : null));
            case "names" -> gated(ex, level, boardLevel, reports::playerNames);
            case "player" -> gated(ex, level, boardLevel, () -> {
                PlayerRecord p = store.playerByName(q.getOrDefault("nom", ""));
                return p == null || (level < STAFF && !reports.listed(p)) ? error("Joueur inconnu") : reports.playerPublic(p);
            });
            case "me" -> {
                PlayerRecord p = playerFromCookie(ex);
                if (p == null) sendJson(ex, 401, error("Utilise la commande /stats en jeu pour obtenir ton lien personnel."));
                else read(ex, () -> reports.playerPrivate(p, true));
            }
            case "staff/absences" -> gated(ex, level, STAFF, reports::absences);
            case "staff/contacts" -> gated(ex, level, STAFF, reports::contacts);
            case "staff/factions" -> gated(ex, level, STAFF, reports::factions);
            case "staff/player" -> gated(ex, level, STAFF, () -> {
                PlayerRecord p = q.containsKey("uuid") ? store.player(q.get("uuid")) : store.playerByName(q.getOrDefault("nom", ""));
                return p == null ? error("Joueur inconnu") : reports.playerPrivate(p, true);
            });
            default -> sendJson(ex, 404, error("Données inconnues"));
        }
    }

    private void gated(HttpExchange ex, int level, int required, Supplier<JsonElement> body) throws IOException {
        if (level < required) {
            sendJson(ex, 403, error(required == STAFF ? "Réservé au staff." : "Réservé aux joueurs : tape /stats en jeu pour obtenir ton lien."));
            return;
        }
        read(ex, body);
    }

    private void read(HttpExchange ex, Supplier<JsonElement> body) throws IOException {
        JsonElement out;
        store.lock.readLock().lock();
        try {
            out = body.get();
        } catch (IllegalArgumentException e) {
            out = null;
        } finally {
            store.lock.readLock().unlock();
        }
        if (out == null) {
            sendJson(ex, 400, error("Paramètre invalide"));
            return;
        }
        int code = out.isJsonObject() && out.getAsJsonObject().has("error") ? 404 : 200;
        sendJson(ex, code, out);
    }

    /** Le staff marque un joueur comme contacté (ou annule). Seule écriture possible depuis le site. */
    private void contact(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8);
        String key;
        boolean done;
        try {
            JsonObject o = JsonParser.parseString(body).getAsJsonObject();
            key = o.get("key").getAsString().trim().toLowerCase();
            done = !o.has("done") || o.get("done").getAsBoolean();
        } catch (Exception e) {
            sendJson(ex, 400, error("Requête invalide"));
            return;
        }
        if (key.isEmpty() || key.length() > 64) {
            sendJson(ex, 400, error("Requête invalide"));
            return;
        }
        store.lock.writeLock().lock();
        try {
            if (done) store.server.contacted.put(key, System.currentTimeMillis());
            else store.server.contacted.remove(key);
        } finally {
            store.lock.writeLock().unlock();
        }
        store.saveAsync();
        sendJson(ex, 200, new JsonObject());
    }

    /** Bouton « Absence » : ouvre (ou ferme) un ticket d'absence non justifiée sur Discord avec le joueur. */
    private void absence(HttpExchange ex) throws IOException {
        JsonObject req;
        try {
            req = JsonParser.parseString(new String(ex.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            sendJson(ex, 400, error("Requête invalide"));
            return;
        }
        String name = req.has("name") ? req.get("name").getAsString().trim() : "";
        String discordId = req.has("discordId") && !req.get("discordId").isJsonNull() ? req.get("discordId").getAsString().trim() : null;
        boolean close = req.has("action") && "fermer".equals(req.get("action").getAsString());
        if (name.isEmpty() || name.length() > 64) {
            sendJson(ex, 400, error("Joueur invalide"));
            return;
        }
        JsonObject info;
        fr.citizen.stats.data.TicketInfo existing;
        store.lock.readLock().lock();
        try {
            info = reports.absenceInfo(name, discordId);
            existing = info.has("discordId") ? store.server.tickets.get(info.get("discordId").getAsString()) : null;
        } finally {
            store.lock.readLock().unlock();
        }
        if (info.has("error")) {
            sendJson(ex, 400, info);
            return;
        }
        String id = info.get("discordId").getAsString();
        JsonObject out = new JsonObject();
        try {
            if (close) {
                if (existing != null) tickets.close(existing.channelId);
                forgetTicket(id);
                out.addProperty("message", "Ticket fermé.");
                sendJson(ex, 200, out);
                return;
            }
            if (existing != null && tickets.exists(existing.channelId)) {
                out.addProperty("message", "Un ticket est déjà ouvert pour ce joueur.");
                out.addProperty("url", tickets.url(existing.channelId));
                sendJson(ex, 200, out);
                return;
            }
            long days = info.get("days").getAsLong();
            String pseudo = info.get("pseudo").getAsString();
            String message = StatsConfig.get().absence_message
                    .replace("{mention}", "<@" + id + ">")
                    .replace("{pseudo}", pseudo)
                    .replace("{jours}", days >= 0 ? String.valueOf(days) : "plusieurs")
                    .replace("{derniere}", info.get("last").getAsString());
            fr.citizen.stats.track.DiscordTickets.Result r = tickets.open(id, pseudo, message);
            store.lock.writeLock().lock();
            try {
                fr.citizen.stats.data.TicketInfo t = new fr.citizen.stats.data.TicketInfo();
                t.channelId = r.channelId();
                t.name = pseudo;
                t.createdAt = System.currentTimeMillis();
                store.server.tickets.put(id, t);
            } finally {
                store.lock.writeLock().unlock();
            }
            store.saveAsync();
            out.addProperty("message", "Ticket d'absence ouvert pour " + pseudo + ".");
            out.addProperty("url", r.url());
            sendJson(ex, 200, out);
        } catch (fr.citizen.stats.track.DiscordDirectory.DiscordException e) {
            CitizenStats.LOGGER.warn("Citizen Stats : ticket d'absence impossible ({} {})", e.status, e.getMessage());
            sendJson(ex, 502, error(fr.citizen.stats.track.DiscordTickets.explain(e)));
        }
    }

    /** Absence justifiée : donner ou retirer le grade Absent, ou marquer comme vérifiée. */
    private void justify(HttpExchange ex) throws IOException {
        JsonObject req;
        try {
            req = JsonParser.parseString(new String(ex.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            sendJson(ex, 400, error("Requête invalide"));
            return;
        }
        String action = req.has("action") ? req.get("action").getAsString() : "";
        String name = req.has("name") ? req.get("name").getAsString().trim() : "";
        String discordId = req.has("discordId") && !req.get("discordId").isJsonNull() ? req.get("discordId").getAsString().trim() : null;
        String returnDate = req.has("returnDate") && !req.get("returnDate").isJsonNull() ? req.get("returnDate").getAsString().trim() : null;
        String reason = req.has("reason") && !req.get("reason").isJsonNull() ? req.get("reason").getAsString().trim() : "";
        if (returnDate != null && !returnDate.isEmpty()) {
            try {
                LocalDate.parse(returnDate);
            } catch (Exception e) {
                sendJson(ex, 400, error("Date de retour invalide"));
                return;
            }
        }
        if (reason.length() > 200) reason = reason.substring(0, 200);
        JsonObject info;
        store.lock.readLock().lock();
        try {
            info = discordId != null && discordId.matches("\\d{15,21}") && name.isEmpty() ? null : reports.absenceInfo(name.isEmpty() ? discordId : name, discordId);
        } finally {
            store.lock.readLock().unlock();
        }
        String id = info == null ? discordId : info.has("discordId") ? info.get("discordId").getAsString() : null;
        if (id == null) {
            sendJson(ex, 400, info != null && info.has("error") ? info : error("Aucun compte Discord lié à ce joueur."));
            return;
        }
        String pseudo = info != null && info.has("pseudo") ? info.get("pseudo").getAsString() : name;
        JsonObject out = new JsonObject();
        try {
            switch (action) {
                case "donner" -> {
                    absences.give(id, pseudo, returnDate, reason);
                    out.addProperty("message", pseudo + " est en absence justifiée (grade Absent donné sur Discord).");
                }
                case "retirer" -> {
                    absences.remove(id);
                    out.addProperty("message", "Absence justifiée terminée pour " + pseudo + ".");
                }
                case "verifie" -> {
                    if (!absences.checked(id, returnDate)) {
                        sendJson(ex, 400, error("Ce joueur n'est pas en absence justifiée."));
                        return;
                    }
                    out.addProperty("message", "Absence vérifiée : prochaine vérification dans " + StatsConfig.get().absence_check_days + " jours.");
                }
                default -> {
                    sendJson(ex, 400, error("Action inconnue"));
                    return;
                }
            }
            sendJson(ex, 200, out);
        } catch (fr.citizen.stats.track.DiscordDirectory.DiscordException e) {
            CitizenStats.LOGGER.warn("Citizen Stats : grade Absent impossible ({} {})", e.status, e.getMessage());
            sendJson(ex, 502, error(fr.citizen.stats.track.DiscordTickets.explain(e)));
        }
    }

    private void forgetTicket(String discordId) {
        store.lock.writeLock().lock();
        try {
            store.server.tickets.remove(discordId);
        } finally {
            store.lock.writeLock().unlock();
        }
        store.saveAsync();
    }

    /** Ajout ou retrait d'un membre dans un groupe suivi à la main (mancies). */
    private void group(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8);
        JsonObject req;
        try {
            req = JsonParser.parseString(body).getAsJsonObject();
        } catch (Exception e) {
            sendJson(ex, 400, error("Requête invalide"));
            return;
        }
        String group = req.has("group") ? req.get("group").getAsString() : "";
        String action = req.has("action") ? req.get("action").getAsString() : "";
        String value = req.has("value") ? req.get("value").getAsString().trim() : "";
        if (!StatsConfig.get().manual_groups.contains(group) || value.isEmpty() || value.length() > 80) {
            sendJson(ex, 400, error("Groupe ou joueur invalide"));
            return;
        }
        JsonObject out;
        String searched = action.equals("retirer") ? null : reports.searchDiscord(value);
        store.lock.writeLock().lock();
        try {
            out = action.equals("retirer") ? reports.removeFromGroup(group, value) : reports.addToGroup(group, value, searched);
        } finally {
            store.lock.writeLock().unlock();
        }
        if (!out.has("error")) store.saveAsync();
        sendJson(ex, out.has("error") ? 400 : 200, out);
    }

    // ------------------------------------------------------------------ authentification

    private static int required(String access) {
        return switch (StatsConfig.access(access)) {
            case "staff" -> STAFF;
            case "joueurs" -> PLAYER;
            default -> PUBLIC;
        };
    }

    private int level(HttpExchange ex) {
        String sid = cookie(ex, "cs_staff");
        if (sid != null) {
            Long exp = staffSessions.get(sid);
            if (exp != null && exp > System.currentTimeMillis()) return STAFF;
            if (exp != null) staffSessions.remove(sid);
        }
        return playerFromCookie(ex) != null ? PLAYER : PUBLIC;
    }

    private PlayerRecord playerFromCookie(HttpExchange ex) {
        String t = cookie(ex, "cs_joueur");
        if (t == null) return null;
        store.lock.readLock().lock();
        try {
            return store.playerByToken(t);
        } finally {
            store.lock.readLock().unlock();
        }
    }

    private void playerLink(HttpExchange ex, String token) throws IOException {
        PlayerRecord p;
        store.lock.readLock().lock();
        try {
            p = store.playerByToken(token);
        } finally {
            store.lock.readLock().unlock();
        }
        if (p == null) {
            redirect(ex, "/#/lien-invalide", null);
            return;
        }
        redirect(ex, "/#/moi", "cs_joueur=" + token + "; Path=/; Max-Age=31536000; HttpOnly; SameSite=Lax");
    }

    private void staffLink(HttpExchange ex, String key) throws IOException {
        Long exp = key == null ? null : staffLinks.remove(key);
        if (exp == null || exp < System.currentTimeMillis()) {
            redirect(ex, "/#/connexion?expire=1", null);
            return;
        }
        redirect(ex, "/#/staff", "cs_staff=" + newStaffSession() + "; Path=/; Max-Age=" + STAFF_SESSION_MS / 1000 + "; HttpOnly; SameSite=Lax");
    }

    private String newStaffSession() {
        long now = System.currentTimeMillis();
        staffSessions.values().removeIf(v -> v < now);
        String sid = StatsStore.newToken() + StatsStore.newToken();
        staffSessions.put(sid, now + STAFF_SESSION_MS);
        return sid;
    }

    private void login(HttpExchange ex) throws IOException {
        String ip = ex.getRemoteAddress().getAddress().getHostAddress();
        long now = System.currentTimeMillis();
        Long locked = lockedUntil.get(ip);
        if (locked != null && locked > now) {
            sendJson(ex, 429, error("Trop d'essais. Réessaie dans quelques minutes."));
            return;
        }
        String body = new String(ex.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8);
        String pw = "";
        try {
            JsonObject o = JsonParser.parseString(body).getAsJsonObject();
            if (o.has("password")) pw = o.get("password").getAsString();
        } catch (Exception ignored) { }
        String expected = StatsConfig.get().staff_password;
        boolean ok = !expected.isEmpty() && MessageDigest.isEqual(pw.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
        if (!ok) {
            int[] f = failures.computeIfAbsent(ip, k -> new int[1]);
            if (++f[0] >= 8) {
                lockedUntil.put(ip, now + 10 * 60_000L);
                f[0] = 0;
            }
            try {
                Thread.sleep(700);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            sendJson(ex, 403, error("Mot de passe incorrect."));
            return;
        }
        failures.remove(ip);
        ex.getResponseHeaders().add("Set-Cookie", "cs_staff=" + newStaffSession() + "; Path=/; Max-Age=" + STAFF_SESSION_MS / 1000 + "; HttpOnly; SameSite=Lax");
        sendJson(ex, 200, new JsonObject());
    }

    // ------------------------------------------------------------------ utilitaires

    private static LocalDate date(String s) {
        if (s == null || s.isBlank()) return Time.today();
        try {
            return LocalDate.parse(s);
        } catch (Exception e) {
            throw new IllegalArgumentException("date");
        }
    }

    private static YearMonth month(String s) {
        if (s == null || s.isBlank()) return YearMonth.from(Time.today());
        try {
            return YearMonth.parse(s);
        } catch (Exception e) {
            throw new IllegalArgumentException("mois");
        }
    }

    private static int year(String s) {
        if (s == null || s.isBlank()) return Time.today().getYear();
        try {
            int y = Integer.parseInt(s);
            if (y < 2000 || y > 2200) throw new IllegalArgumentException("annee");
            return y;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("annee");
        }
    }

    private static JsonObject error(String msg) {
        JsonObject o = new JsonObject();
        o.addProperty("error", msg);
        return o;
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null || raw.isEmpty()) return m;
        for (String part : raw.split("&")) {
            int i = part.indexOf('=');
            String k = i < 0 ? part : part.substring(0, i);
            String v = i < 0 ? "" : part.substring(i + 1);
            m.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
        return m;
    }

    private static String cookie(HttpExchange ex, String name) {
        for (String header : ex.getRequestHeaders().getOrDefault("Cookie", java.util.List.of())) {
            for (String c : header.split(";")) {
                String t = c.trim();
                if (t.startsWith(name + "=")) {
                    String v = t.substring(name.length() + 1);
                    return v.isEmpty() ? null : v;
                }
            }
        }
        return null;
    }

    private static void redirect(HttpExchange ex, String location, String setCookie) throws IOException {
        if (setCookie != null) ex.getResponseHeaders().add("Set-Cookie", setCookie);
        ex.getResponseHeaders().set("Location", location);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(302, -1);
    }

    private void sendAsset(HttpExchange ex, String name, String type) throws IOException {
        byte[] data = assets.get(name);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.sendResponseHeaders(200, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    private static void sendJson(HttpExchange ex, int code, JsonElement body) throws IOException {
        byte[] data = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.sendResponseHeaders(code, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }
}
