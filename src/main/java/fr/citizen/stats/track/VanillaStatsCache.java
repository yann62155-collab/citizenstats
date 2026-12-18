package fr.citizen.stats.track;

import fr.citizen.stats.CitizenStats;

import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Relit en arrière-plan les fichiers world/stats/*.json (écrits par Minecraft à chaque sauvegarde du monde
 * et à chaque déconnexion). Seuls les fichiers modifiés sont relus.
 */
public final class VanillaStatsCache {
    private final Path statsDir;
    private final Map<String, VanillaStats> stats = new ConcurrentHashMap<>();
    private final Map<String, Long> mtimes = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "CitizenStats-Stats");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    public volatile long lastRefresh;

    public VanillaStatsCache(Path statsDir) { this.statsDir = statsDir; }

    public VanillaStats get(String uuid) { return stats.get(uuid); }

    public Map<String, VanillaStats> all() { return stats; }

    public void refreshAsync() {
        if (worker.isShutdown() || !running.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try {
                refresh();
            } finally {
                running.set(false);
            }
        });
    }

    /** Lecture bloquante (démarrage). */
    public void refresh() {
        if (!Files.isDirectory(statsDir)) return;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(statsDir, "*.json")) {
            for (Path f : ds) {
                String uuid = f.getFileName().toString().replace(".json", "");
                if (uuid.length() != 36) continue;
                try {
                    long mt = Files.getLastModifiedTime(f).toMillis();
                    Long prev = mtimes.get(uuid);
                    if (prev != null && prev == mt) continue;
                    stats.put(uuid, VanillaStats.read(f));
                    mtimes.put(uuid, mt);
                } catch (Exception e) {
                    CitizenStats.LOGGER.debug("Citizen Stats : statistiques de {} illisibles pour l'instant", uuid);
                }
            }
        } catch (Exception e) {
            CitizenStats.LOGGER.warn("Citizen Stats : lecture de world/stats impossible", e);
        }
        lastRefresh = System.currentTimeMillis();
    }

    /** Tâche de fond sur le même thread que les lectures de statistiques. */
    public void runAsync(Runnable r) {
        if (!worker.isShutdown()) worker.execute(r);
    }

    public void close() { worker.shutdownNow(); }
}
