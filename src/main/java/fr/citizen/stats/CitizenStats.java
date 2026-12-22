package fr.citizen.stats;

import fr.citizen.stats.data.StatsStore;
import fr.citizen.stats.track.Tracker;
import fr.citizen.stats.track.VanillaStatsCache;
import fr.citizen.stats.web.WebServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Citizen Stats : statistiques des joueurs et fréquentation du serveur Citizen.
 * Mod serveur uniquement, consultation sur le site (port 30014 par défaut).
 */
@Mod(CitizenStats.MOD_ID)
public class CitizenStats {
    public static final String MOD_ID = "citizenstats";
    public static final Logger LOGGER = LoggerFactory.getLogger("CitizenStats");

    private static volatile Tracker tracker;
    private static volatile WebServer web;

    public CitizenStats(IEventBus modBus) {
        NeoForge.EVENT_BUS.addListener(StatsCommand::register);
        NeoForge.EVENT_BUS.addListener(CitizenStats::onStarted);
        NeoForge.EVENT_BUS.addListener(CitizenStats::onStopping);
        NeoForge.EVENT_BUS.addListener(CitizenStats::onLogin);
        NeoForge.EVENT_BUS.addListener(CitizenStats::onLogout);
        NeoForge.EVENT_BUS.addListener(CitizenStats::onTick);
        NeoForge.EVENT_BUS.addListener(CitizenStats::onDeath);
    }

    public static Tracker tracker() { return tracker; }

    public static WebServer web() { return web; }

    private static void onStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        if (!server.isDedicatedServer()) {
            LOGGER.info("Citizen Stats : partie solo, mod inactif");
            return;
        }
        StatsConfig.load();
        Integrations.detect();
        StatsStore store = new StatsStore(server.getWorldPath(LevelResource.ROOT).resolve(MOD_ID));
        store.load();
        VanillaStatsCache vanilla = new VanillaStatsCache(server.getWorldPath(LevelResource.PLAYER_STATS_DIR));
        Tracker t = new Tracker(server, store, vanilla);
        t.start();
        tracker = t;
        WebServer w = new WebServer(store, vanilla, t.whitelist());
        w.start();
        web = w;
    }

    private static void onStopping(ServerStoppingEvent event) {
        WebServer w = web;
        web = null;
        if (w != null) w.stop();
        Tracker t = tracker;
        tracker = null;
        if (t != null) t.stop();
        LOGGER.info("Citizen Stats : statistiques sauvegardées");
    }

    private static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        Tracker t = tracker;
        if (t != null) t.onLogin(event);
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        Tracker t = tracker;
        if (t != null) t.onLogout(event);
    }

    private static void onTick(ServerTickEvent.Post event) {
        Tracker t = tracker;
        if (t != null) t.onTick(event);
    }

    private static void onDeath(LivingDeathEvent event) {
        Tracker t = tracker;
        if (t != null) t.onDeath(event);
    }
}
