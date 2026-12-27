package fr.citizen.stats.track;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import fr.citizen.stats.CitizenStats;
import fr.citizen.stats.StatsConfig;
import fr.citizen.stats.Time;
import fr.citizen.stats.data.DayRecord;
import fr.citizen.stats.data.PlayerRecord;
import fr.citizen.stats.data.StatsStore;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Suivi des connexions, du temps de jeu et de la fréquentation (thread serveur). */
public final class Tracker {
    private static final long MINUTE = 60_000L;
    /** Au-delà, un écart entre deux mesures est considéré comme un gel/saut d'horloge et plafonné. */
    private static final long MAX_CREDIT = 5 * MINUTE;

    private final MinecraftServer server;
    private final StatsStore store;
    private final VanillaStatsCache vanilla;
    private final WhitelistSource whitelist = new WhitelistSource();
    private final DiscordDirectory directory = new DiscordDirectory();
    private final FactionSource factions;
    private final DiscordTickets tickets = new DiscordTickets(directory);
    private final AbsenceManager absences;
    private long nextSample;
    private long nextSave;
    private long nextVanilla;
    private String currentDay;
    private int tickCounter;
    private long whitelistMtime;

    public Tracker(MinecraftServer server, StatsStore store, VanillaStatsCache vanilla) {
        this.server = server;
        this.store = store;
        this.vanilla = vanilla;
        this.factions = new FactionSource(server.getWorldPath(LevelResource.ROOT));
        this.absences = new AbsenceManager(store, directory);
        directory.setKnownIds(() -> {
            java.util.Set<String> ids = whitelist.allDiscordIds();
            store.lock.readLock().lock();
            try {
                ids.addAll(store.server.justified.keySet());
                ids.addAll(store.server.tickets.keySet());
                store.server.groups.values().forEach(l -> l.forEach(g -> { if (!g.discordId.isEmpty()) ids.add(g.discordId); }));
            } finally {
                store.lock.readLock().unlock();
            }
            return ids;
        });
    }

    public StatsStore store() { return store; }

    public VanillaStatsCache vanilla() { return vanilla; }

    public MinecraftServer server() { return server; }

    public WhitelistSource whitelist() { return whitelist; }

    public DiscordDirectory directory() { return directory; }

    public FactionSource factions() { return factions; }

    public DiscordTickets tickets() { return tickets; }

    public AbsenceManager absences() { return absences; }

    // ------------------------------------------------------------------ démarrage / arrêt

    public void start() {
        long now = System.currentTimeMillis();
        whitelist.reload(server, true);
        factions.reload();
        store.lock.writeLock().lock();
        try {
            recoverAfterCrash(now);
            boolean firstStart = !store.server.whitelistImported;
            importWhitelist(now, firstStart);
            importVanillaPlayers(now, firstStart);
            store.server.whitelistImported = true;
            store.pruneDaily();
            store.dayForWrite(Time.dayKey(now));
        } finally {
            store.lock.writeLock().unlock();
        }
        backfillAsync(null);
        store.cleanupSessions();
        currentDay = Time.dayKey(now);
        nextSample = now + MINUTE;
        nextSave = now + StatsConfig.get().save_interval_minutes * MINUTE;
        nextVanilla = now + StatsConfig.get().vanilla_refresh_minutes * MINUTE;
        store.saveAsync();
        vanilla.refreshAsync();
        absences.start();
    }

    public void stop() {
        long now = System.currentTimeMillis();
        store.lock.writeLock().lock();
        try {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                PlayerRecord r = store.player(p.getStringUUID());
                if (r != null && r.online) {
                    credit(r, now, dimension(p));
                    closeSession(r, now, "arrêt du serveur");
                }
            }
            store.onlineNow = 0;
        } finally {
            store.lock.writeLock().unlock();
        }
        absences.stop();
        store.saveAndClose();
        store.clearHeartbeat();
        vanilla.close();
    }

    /** Sessions restées ouvertes lors d'un crash : fermées à l'heure du dernier battement connu. */
    private void recoverAfterCrash(long now) {
        JsonObject hb = store.readHeartbeat();
        if (hb == null || !hb.has("open")) return;
        long time = hb.has("time") ? hb.get("time").getAsLong() : 0;
        if (time <= 0 || time > now) time = now;
        JsonArray open = hb.getAsJsonArray("open");
        int n = 0;
        for (JsonElement el : open) {
            JsonObject s = el.getAsJsonObject();
            String uuid = s.get("uuid").getAsString();
            long start = s.get("start").getAsLong();
            PlayerRecord r = store.getOrCreate(uuid, s.has("name") ? s.get("name").getAsString() : "", now, "connexion");
            store.logSession(uuid, r.name, start, Math.max(start, time), "interruption (crash ou arrêt brutal)");
            r.lastLogout = Math.max(r.lastLogout, time);
            r.lastSeen = Math.max(r.lastSeen, time);
            store.dayForWrite(Time.dayKey(time)).disconnections++;
            n++;
        }
        if (n > 0) CitizenStats.LOGGER.warn("Citizen Stats : {} session(s) interrompue(s) récupérée(s) après un arrêt brutal", n);
        store.clearHeartbeat();
    }

    /** Lecture seule de whitelist.json : crée les profils des joueurs déjà autorisés, sans jamais toucher à la whitelist. */
    private void importWhitelist(long now, boolean firstStart) {
        File file = server.getPlayerList().getWhiteList().getFile();
        if (file == null || !file.exists()) return;
        whitelistMtime = file.lastModified();
        int added = 0;
        try {
            JsonElement root = JsonParser.parseString(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            if (!root.isJsonArray()) return;
            for (JsonElement el : root.getAsJsonArray()) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                if (!o.has("uuid")) continue;
                String uuid = o.get("uuid").getAsString();
                String name = o.has("name") ? o.get("name").getAsString() : "";
                try {
                    UUID.fromString(uuid);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (store.player(uuid) != null) {
                    if (!name.isEmpty() && store.player(uuid).name.isEmpty()) store.player(uuid).name = name;
                    continue;
                }
                PlayerRecord r = store.getOrCreate(uuid, name, now, "whitelist");
                r.preexisting = firstStart;
                added++;
            }
        } catch (Exception e) {
            CitizenStats.LOGGER.error("Citizen Stats : lecture de la whitelist impossible", e);
            return;
        }
        if (added > 0) CitizenStats.LOGGER.info("Citizen Stats : {} joueur(s) de la whitelist enregistré(s)", added);
    }

    /** Joueurs ayant déjà joué avant l'installation (fichiers de statistiques vanilla). */
    private void importVanillaPlayers(long now, boolean firstStart) {
        Path dir = server.getWorldPath(LevelResource.PLAYER_STATS_DIR);
        if (!Files.isDirectory(dir)) return;
        GameProfileCache cache = server.getProfileCache();
        int added = 0;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.json")) {
            for (Path f : ds) {
                String uuid = f.getFileName().toString().replace(".json", "");
                if (uuid.length() != 36 || store.player(uuid) != null) continue;
                UUID id;
                try {
                    id = UUID.fromString(uuid);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                String name = "";
                if (cache != null) {
                    Optional<GameProfile> gp = cache.get(id);
                    if (gp.isPresent()) name = gp.get().getName();
                }
                PlayerRecord r = store.getOrCreate(uuid, name, now, "statistiques");
                r.preexisting = true;
                added++;
            }
        } catch (Exception e) {
            CitizenStats.LOGGER.warn("Citizen Stats : import des anciens joueurs impossible", e);
        }
        if (added > 0) CitizenStats.LOGGER.info("Citizen Stats : {} ancien(s) joueur(s) retrouvé(s) via leurs statistiques", added);
        fillMissingNames();
        if (firstStart) CitizenStats.LOGGER.info("Citizen Stats : premier démarrage, début du suivi de fréquentation");
    }

    /** Pseudos manquants : lus dans usercache.json (cache des profils de Minecraft). */
    private void fillMissingNames() {
        boolean missing = false;
        for (PlayerRecord p : store.players()) if (p.name.isEmpty()) { missing = true; break; }
        if (!missing) return;
        Path cache = Path.of("usercache.json");
        if (!Files.exists(cache)) return;
        try {
            JsonElement root = JsonParser.parseString(Files.readString(cache, StandardCharsets.UTF_8));
            if (!root.isJsonArray()) return;
            for (JsonElement el : root.getAsJsonArray()) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                if (!o.has("uuid") || !o.has("name")) continue;
                PlayerRecord p = store.player(o.get("uuid").getAsString());
                if (p != null && p.name.isEmpty()) p.name = o.get("name").getAsString();
            }
        } catch (Exception e) {
            CitizenStats.LOGGER.debug("Citizen Stats : usercache.json illisible");
        }
    }

    /** Whitelist modifiée pendant que le serveur tourne (ajout manuel, Citizen Discord...) : nouveaux profils créés aussitôt. */
    private void checkWhitelist(long now) {
        whitelist.reload(server, false);
        factions.reload();
        if (directory.due()) vanilla.runAsync(() -> {
            directory.refresh();
            absences.sync();
        });
        File file = server.getPlayerList().getWhiteList().getFile();
        if (file == null || !file.exists() || file.lastModified() == whitelistMtime) return;
        store.lock.writeLock().lock();
        try {
            importWhitelist(now, false);
            fillMissingNames();
        } finally {
            store.lock.writeLock().unlock();
        }
        backfillAsync(null);
    }

    /**
     * Joueurs jamais vus en direct par le mod : dates retrouvées dans les fichiers de Minecraft,
     * lues en arrière-plan puis appliquées sous verrou.
     */
    private void backfillAsync(Set<String> only) {
        List<String> todo = new ArrayList<>();
        store.lock.readLock().lock();
        try {
            for (PlayerRecord p : store.players()) {
                if (p.online || (p.firstSeen > 0 && p.lastSeen > 0)) continue;
                if (only == null || only.contains(p.uuid)) todo.add(p.uuid);
            }
        } finally {
            store.lock.readLock().unlock();
        }
        if (todo.isEmpty()) return;
        Path playerData = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        Path stats = server.getWorldPath(LevelResource.PLAYER_STATS_DIR);
        Path adv = server.getWorldPath(LevelResource.PLAYER_ADVANCEMENTS_DIR);
        vanilla.runAsync(() -> {
            Map<String, long[]> found = Backfill.compute(todo, playerData, stats, adv);
            if (found.isEmpty()) return;
            int n = 0;
            store.lock.writeLock().lock();
            try {
                for (Map.Entry<String, long[]> e : found.entrySet()) {
                    PlayerRecord p = store.player(e.getKey());
                    if (p == null || p.online) continue;
                    long first = e.getValue()[0], last = e.getValue()[1];
                    if (p.lastSeen <= 0 && last > 0) {
                        p.lastSeen = last;
                        p.lastLogout = last;
                        p.lastSeenEstimated = true;
                        n++;
                    }
                    if (p.firstSeen <= 0 && first > 0) {
                        p.firstSeen = first;
                        p.firstSeenEstimated = true;
                    }
                    p.preexisting = true;
                }
            } finally {
                store.lock.writeLock().unlock();
            }
            if (n > 0) CitizenStats.LOGGER.info("Citizen Stats : dates de connexion retrouvées pour {} ancien(s) joueur(s)", n);
            store.saveAsync();
        });
    }

    // ------------------------------------------------------------------ événements

    public void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        long now = System.currentTimeMillis();
        StatsConfig cfg = StatsConfig.get();
        if (cfg.absent_blocks_login && absences.isAbsent(whitelist.discordOf(p.getGameProfile().getName()))) {
            p.connection.disconnect(net.minecraft.network.chat.Component.literal("Tu es en absence justifiée sur Citizen (grade « " + cfg.absent_role_name + " » sur Discord).\n\n"
                    + "Pour revenir, va sur le Discord dans le salon #" + cfg.absent_return_channel + " et clique sur ✅, puis reconnecte-toi."));
            CitizenStats.LOGGER.info("Citizen Stats : connexion refusée à {} (absence justifiée en cours)", p.getGameProfile().getName());
            return;
        }
        store.lock.writeLock().lock();
        try {
            PlayerRecord r = store.getOrCreate(p.getStringUUID(), p.getGameProfile().getName(), now, "connexion");
            if (r.online) closeSession(r, now, "reconnexion (session en double)");
            String key = Time.dayKey(now);
            DayRecord day = store.dayForWrite(key);
            if (r.lastSeen > 0 && now - r.lastSeen >= cfg.return_after_days * 86_400_000L) day.returns++;
            if (r.firstSeen <= 0) {
                r.firstSeen = now;
                if (!r.preexisting) day.newPlayers++;
            }
            r.connections++;
            r.lastSeenEstimated = false;
            r.lastLogin = now;
            r.lastSeen = now;
            r.online = true;
            r.sessionStart = now;
            r.lastCredit = now;
            store.server.totalConnections++;
            day.connections++;
            day.hourConnections[Time.hour(now)]++;
            day.players.add(r.uuid);
            int count = server.getPlayerCount();
            store.onlineNow = count;
            updateConcurrent(day, now, count);
        } finally {
            store.lock.writeLock().unlock();
        }
    }

    public void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        long now = System.currentTimeMillis();
        store.lock.writeLock().lock();
        try {
            PlayerRecord r = store.player(p.getStringUUID());
            if (r == null || !r.online) return;
            credit(r, now, dimension(p));
            closeSession(r, now, "déconnexion");
            store.onlineNow = Math.max(0, server.getPlayerCount() - 1);
        } finally {
            store.lock.writeLock().unlock();
        }
        heartbeat(now);
    }

    public void onDeath(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide() || !(event.getSource().getEntity() instanceof ServerPlayer killer)) return;
        if (!isBoss(victim)) return;
        store.lock.writeLock().lock();
        try {
            PlayerRecord r = store.getOrCreate(killer.getStringUUID(), killer.getGameProfile().getName(), System.currentTimeMillis(), "connexion");
            r.bossKills++;
        } finally {
            store.lock.writeLock().unlock();
        }
    }

    private static boolean isBoss(LivingEntity e) {
        EntityType<?> type = e.getType();
        if (type.is(Tags.EntityTypes.BOSSES)) return true;
        ResourceLocation id = EntityType.getKey(type);
        return id != null && StatsConfig.get().extra_bosses.contains(id.toString());
    }

    public void onTick(ServerTickEvent.Post event) {
        if (++tickCounter < 20) return;
        tickCounter = 0;
        long now = System.currentTimeMillis();
        if (now >= nextSample) {
            checkWhitelist(now);
            sample(now);
            nextSample = now + MINUTE;
        }
        if (now >= nextSave) {
            store.saveAsync();
            nextSave = now + StatsConfig.get().save_interval_minutes * MINUTE;
        }
        if (now >= nextVanilla) {
            vanilla.refreshAsync();
            nextVanilla = now + StatsConfig.get().vanilla_refresh_minutes * MINUTE;
        }
    }

    /** Mesure de chaque minute : présence du serveur, joueurs connectés, temps de jeu. */
    private void sample(long now) {
        String key = Time.dayKey(now);
        int hour = Time.hour(now);
        store.lock.writeLock().lock();
        try {
            if (!key.equals(currentDay)) {
                currentDay = key;
                store.pruneDaily();
            }
            DayRecord day = store.dayForWrite(key);
            var list = server.getPlayerList().getPlayers();
            int count = list.size();
            day.uptimeMinutes++;
            day.hourUptime[hour]++;
            day.hourPlayerMinutes[hour] += count;
            for (ServerPlayer p : list) {
                PlayerRecord r = store.player(p.getStringUUID());
                if (r == null || !r.online) continue;
                credit(r, now, dimension(p));
                r.lastSeen = now;
                day.players.add(r.uuid);
            }
            store.onlineNow = count;
            updateConcurrent(day, now, count);
        } finally {
            store.lock.writeLock().unlock();
        }
        heartbeat(now);
    }

    private void updateConcurrent(DayRecord day, long now, int count) {
        int hour = Time.hour(now);
        if (count > day.maxConcurrent) day.maxConcurrent = count;
        if (count > day.hourMax[hour]) day.hourMax[hour] = count;
        if (count > store.server.recordConcurrent) {
            store.server.recordConcurrent = count;
            store.server.recordAt = now;
        }
    }

    /** Ajoute le temps écoulé depuis la dernière mesure (sous verrou en écriture). */
    private void credit(PlayerRecord r, long now, String dim) {
        long delta = Math.min(now - r.lastCredit, MAX_CREDIT);
        r.lastCredit = now;
        if (delta <= 0) return;
        String day = Time.dayKey(now);
        r.trackedPlayMs += delta;
        r.daily.merge(day, delta, Long::sum);
        r.monthly.merge(day.substring(0, 7), delta, Long::sum);
        r.dimensions.merge(dim, delta, Long::sum);
        store.dayForWrite(day).playMs += delta;
    }

    private void closeSession(PlayerRecord r, long now, String reason) {
        store.logSession(r.uuid, r.name, r.sessionStart, now, reason);
        r.online = false;
        r.lastLogout = now;
        r.lastSeen = now;
        store.dayForWrite(Time.dayKey(now)).disconnections++;
    }

    private void heartbeat(long now) {
        Map<String, long[]> open = new HashMap<>();
        Map<String, String> names = new HashMap<>();
        store.lock.readLock().lock();
        try {
            for (PlayerRecord r : store.players()) {
                if (!r.online) continue;
                open.put(r.uuid, new long[]{r.sessionStart});
                names.put(r.uuid, r.name);
            }
        } finally {
            store.lock.readLock().unlock();
        }
        store.heartbeatAsync(now, open, names);
    }

    private static String dimension(ServerPlayer p) { return p.level().dimension().location().toString(); }
}
