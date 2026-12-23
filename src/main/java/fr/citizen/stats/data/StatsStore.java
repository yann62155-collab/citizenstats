package fr.citizen.stats.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import fr.citizen.stats.CitizenStats;
import fr.citizen.stats.StatsConfig;
import fr.citizen.stats.Time;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Stockage persistant : world/citizenstats/.
 * Modifications sur le thread serveur (verrou en écriture), lectures du site web (verrou en lecture),
 * écritures disque sur un thread dédié.
 */
public final class StatsStore {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Type PLAYERS_TYPE = new TypeToken<Map<String, PlayerRecord>>() { }.getType();
    private static final Type DAYS_TYPE = new TypeToken<Map<String, DayRecord>>() { }.getType();

    public final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final Path dir;
    private final Path sessionsDir;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "CitizenStats-IO");
        t.setDaemon(true);
        return t;
    });

    private final Map<String, PlayerRecord> players = new HashMap<>();
    private final TreeMap<String, DayRecord> days = new TreeMap<>();
    private final Set<String> dirtyYears = new HashSet<>();
    public ServerRecord server = new ServerRecord();
    /** Nombre de joueurs connectés (mis à jour par le thread serveur). */
    public volatile int onlineNow;

    public StatsStore(Path dir) {
        this.dir = dir;
        this.sessionsDir = dir.resolve("sessions");
    }

    public Path dir() { return dir; }

    // ------------------------------------------------------------------ accès

    public Collection<PlayerRecord> players() { return players.values(); }

    public PlayerRecord player(String uuid) { return players.get(uuid); }

    public PlayerRecord playerByName(String name) {
        for (PlayerRecord p : players.values()) if (p.name.equalsIgnoreCase(name)) return p;
        return null;
    }

    public PlayerRecord playerByToken(String token) {
        if (token == null || token.length() < 16) return null;
        for (PlayerRecord p : players.values()) if (token.equals(p.token)) return p;
        return null;
    }

    /** À appeler sous verrou en écriture. */
    public PlayerRecord getOrCreate(String uuid, String name, long now, String source) {
        PlayerRecord p = players.get(uuid);
        if (p == null) {
            p = new PlayerRecord();
            p.uuid = uuid;
            p.name = name == null ? "" : name;
            p.trackedSince = now;
            p.source = source;
            p.token = newToken();
            players.put(uuid, p);
        } else if (name != null && !name.isEmpty()) {
            p.name = name;
        }
        return p;
    }

    public TreeMap<String, DayRecord> days() { return days; }

    public DayRecord day(String key) { return days.get(key); }

    public DayRecord day(LocalDate d) { return days.get(d.toString()); }

    /** À appeler sous verrou en écriture. */
    public DayRecord dayForWrite(String key) {
        dirtyYears.add(key.substring(0, 4));
        return days.computeIfAbsent(key, DayRecord::new);
    }

    public static String newToken() {
        String chars = "abcdefghijklmnopqrstuvwxyz0123456789";
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 24; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }

    // ------------------------------------------------------------------ chargement

    public void load() {
        try {
            Files.createDirectories(sessionsDir);
        } catch (IOException e) {
            CitizenStats.LOGGER.error("Citizen Stats : impossible de créer {}", dir, e);
        }
        ServerRecord s = readJson(dir.resolve("server.json"), ServerRecord.class);
        server = s == null ? new ServerRecord() : s;
        if (server.contacted == null) server.contacted = new HashMap<>();
        if (server.groups == null) server.groups = new java.util.LinkedHashMap<>();
        if (server.tickets == null) server.tickets = new HashMap<>();
        if (server.justified == null) server.justified = new HashMap<>();
        if (server.absentRoleId == null) server.absentRoleId = "";
        if (server.returnChannelId == null) server.returnChannelId = "";
        if (server.returnMessageId == null) server.returnMessageId = "";

        Map<String, PlayerRecord> loaded = readJson(dir.resolve("players.json"), PLAYERS_TYPE);
        if (loaded != null) {
            for (Map.Entry<String, PlayerRecord> e : loaded.entrySet()) {
                PlayerRecord p = e.getValue();
                if (p == null) continue;
                p.fix();
                if (p.uuid == null || p.uuid.isEmpty()) p.uuid = e.getKey();
                if (p.token.isEmpty()) p.token = newToken();
                players.put(p.uuid, p);
            }
        }
        Path daysDir = dir.resolve("days");
        if (Files.isDirectory(daysDir)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(daysDir, "*.json")) {
                for (Path f : ds) {
                    Map<String, DayRecord> m = readJson(f, DAYS_TYPE);
                    if (m == null) continue;
                    for (Map.Entry<String, DayRecord> e : m.entrySet()) {
                        DayRecord d = e.getValue();
                        if (d == null) continue;
                        d.fix();
                        if (d.date == null || d.date.isEmpty()) d.date = e.getKey();
                        days.put(d.date, d);
                    }
                }
            } catch (IOException e) {
                CitizenStats.LOGGER.error("Citizen Stats : lecture des journées impossible", e);
            }
        }
        if (server.trackingStart <= 0) server.trackingStart = System.currentTimeMillis();
        CitizenStats.LOGGER.info("Citizen Stats : {} joueur(s) et {} journée(s) chargés", players.size(), days.size());
    }

    private static <T> T readJson(Path file, Type type) {
        for (Path f : List.of(file, file.resolveSibling(file.getFileName() + ".bak"))) {
            if (!Files.exists(f)) continue;
            try {
                T v = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), type);
                if (v != null) {
                    if (f != file) CitizenStats.LOGGER.warn("Citizen Stats : {} restauré depuis la sauvegarde .bak", file.getFileName());
                    return v;
                }
            } catch (Exception e) {
                CitizenStats.LOGGER.error("Citizen Stats : fichier {} illisible", f, e);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ sauvegarde

    /** Sauvegarde asynchrone : sérialisation et écriture hors du thread serveur. */
    public void saveAsync() {
        if (io.isShutdown()) return;
        io.execute(this::saveNow);
    }

    /** Sauvegarde bloquante (arrêt du serveur), puis fermeture du thread d'écriture. */
    public void saveAndClose() {
        try {
            io.submit(this::saveNow).get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            CitizenStats.LOGGER.error("Citizen Stats : sauvegarde finale asynchrone échouée, nouvel essai direct", e);
            saveNow();
        }
        io.shutdown();
        try {
            io.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private void saveNow() {
        String playersJson, serverJson;
        Map<String, String> yearsJson = new HashMap<>();
        lock.readLock().lock();
        try {
            playersJson = GSON.toJson(players, PLAYERS_TYPE);
            serverJson = GSON.toJson(server);
            Set<String> years = new HashSet<>(dirtyYears);
            dirtyYears.clear();
            for (String y : years) {
                Map<String, DayRecord> m = new TreeMap<>(days.subMap(y + "-01-01", true, y + "-12-31", true));
                yearsJson.put(y, GSON.toJson(m, DAYS_TYPE));
            }
        } finally {
            lock.readLock().unlock();
        }
        writeAtomic(dir.resolve("players.json"), playersJson);
        writeAtomic(dir.resolve("server.json"), serverJson);
        for (Map.Entry<String, String> e : yearsJson.entrySet()) writeAtomic(dir.resolve("days").resolve(e.getKey() + ".json"), e.getValue());
    }

    /** Taille limitée : détail par jour des joueurs gardé sur la période configurée. Sous verrou en écriture. */
    public void pruneDaily() {
        int keep = Math.max(31, StatsConfig.get().player_daily_retention_days);
        String limit = Time.today().minusDays(keep).toString();
        for (PlayerRecord p : players.values()) {
            if (!p.daily.isEmpty() && p.daily.firstKey().compareTo(limit) < 0) p.daily.headMap(limit).clear();
        }
    }

    private static void writeAtomic(Path file, String content) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            if (Files.exists(file)) Files.copy(file, file.resolveSibling(file.getFileName() + ".bak"), StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            CitizenStats.LOGGER.error("Citizen Stats : écriture de {} impossible", file, e);
        }
    }

    // ------------------------------------------------------------------ battement (crash)

    /** Petit fichier écrit chaque minute : sessions ouvertes et heure, pour fermer proprement après un crash. */
    public void heartbeatAsync(long now, Map<String, long[]> open, Map<String, String> names) {
        JsonObject o = new JsonObject();
        o.addProperty("time", now);
        JsonArray arr = new JsonArray();
        for (Map.Entry<String, long[]> e : open.entrySet()) {
            JsonObject s = new JsonObject();
            s.addProperty("uuid", e.getKey());
            s.addProperty("name", names.getOrDefault(e.getKey(), ""));
            s.addProperty("start", e.getValue()[0]);
            arr.add(s);
        }
        o.add("open", arr);
        String json = GSON.toJson(o);
        if (!io.isShutdown()) io.execute(() -> writeAtomic(dir.resolve("heartbeat.json"), json));
    }

    public JsonObject readHeartbeat() {
        Path f = dir.resolve("heartbeat.json");
        if (!Files.exists(f)) return null;
        try {
            return JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    public void clearHeartbeat() {
        try {
            Files.deleteIfExists(dir.resolve("heartbeat.json"));
            Files.deleteIfExists(dir.resolve("heartbeat.json.bak"));
        } catch (IOException ignored) { }
    }

    // ------------------------------------------------------------------ historique des sessions

    public void logSession(String uuid, String name, long start, long end, String reason) {
        JsonObject o = new JsonObject();
        o.addProperty("uuid", uuid);
        o.addProperty("name", name);
        o.addProperty("start", start);
        o.addProperty("end", end);
        o.addProperty("duration", Math.max(0, end - start));
        o.addProperty("reason", reason);
        String line = GSON.toJson(o) + "\n";
        Path file = sessionsDir.resolve(Time.monthKey(start) + ".jsonl");
        Runnable write = () -> {
            try {
                Files.createDirectories(sessionsDir);
                Files.writeString(file, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                CitizenStats.LOGGER.error("Citizen Stats : écriture de session impossible", e);
            }
        };
        if (io.isShutdown()) write.run(); else io.execute(write);
    }

    /** Sessions d'un joueur (les plus récentes d'abord), lues depuis les fichiers mensuels. */
    public List<JsonObject> readSessions(String uuid, int maxMonths, int limit) {
        List<JsonObject> out = new ArrayList<>();
        YearMonth ym = YearMonth.from(Time.today());
        for (int i = 0; i < maxMonths && out.size() < limit; i++, ym = ym.minusMonths(1)) {
            Path f = sessionsDir.resolve(ym + ".jsonl");
            if (!Files.exists(f)) continue;
            List<JsonObject> month = new ArrayList<>();
            try {
                for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    if (line.isBlank() || !line.contains(uuid)) continue;
                    try {
                        JsonElement el = JsonParser.parseString(line);
                        JsonObject o = el.getAsJsonObject();
                        if (uuid.equals(o.get("uuid").getAsString())) month.add(o);
                    } catch (Exception ignored) { }
                }
            } catch (IOException e) {
                CitizenStats.LOGGER.warn("Citizen Stats : lecture de {} impossible", f);
            }
            month.sort((a, b) -> Long.compare(b.get("start").getAsLong(), a.get("start").getAsLong()));
            for (JsonObject o : month) {
                if (out.size() >= limit) break;
                out.add(o);
            }
        }
        return out;
    }

    /** Supprime les fichiers de sessions plus anciens que la durée configurée. */
    public void cleanupSessions() {
        int months = Math.max(1, StatsConfig.get().session_history_months);
        String limit = YearMonth.from(Time.today()).minusMonths(months - 1L).toString();
        if (!Files.isDirectory(sessionsDir)) return;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(sessionsDir, "*.jsonl")) {
            for (Path f : ds) {
                String name = f.getFileName().toString().replace(".jsonl", "");
                if (name.compareTo(limit) < 0) {
                    Files.deleteIfExists(f);
                    CitizenStats.LOGGER.info("Citizen Stats : archive de sessions {} supprimée (plus de {} mois)", name, months);
                }
            }
        } catch (IOException e) {
            CitizenStats.LOGGER.warn("Citizen Stats : nettoyage des sessions impossible", e);
        }
    }
}
