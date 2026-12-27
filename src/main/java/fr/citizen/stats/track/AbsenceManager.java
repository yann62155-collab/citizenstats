package fr.citizen.stats.track;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import fr.citizen.stats.CitizenStats;
import fr.citizen.stats.StatsConfig;
import fr.citizen.stats.data.JustifiedAbsence;
import fr.citizen.stats.data.StatsStore;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Absences justifiées : grade Discord « Absent » + salon « je-ne-suis-plus-absent ».
 * - le staff donne le grade depuis le panel (ou à la main sur Discord, repéré à la lecture des membres) ;
 * - le joueur clique sur ✅ dans le salon de retour : le grade lui est retiré ;
 * - tant qu'il a le grade, il ne peut pas se connecter au serveur Minecraft.
 * Seul le grade « Absent » est créé, donné ou retiré : aucun autre rôle n'est touché.
 */
public final class AbsenceManager {
    private static final String CHECK = "%E2%9C%85";
    private static final long VIEW = 1L << 10, SEND = 1L << 11, HISTORY = 1L << 16, REACT = 1L << 6, MANAGE_CHANNELS = 1L << 4;

    private final StatsStore store;
    private final DiscordDirectory discord;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "CitizenStats-Absences");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean ready;
    private volatile String lastError = "";
    private String botId;

    public AbsenceManager(StatsStore store, DiscordDirectory discord) {
        this.store = store;
        this.discord = discord;
    }

    public String lastError() { return lastError; }

    public boolean ready() { return ready; }

    public void start() {
        timer.scheduleWithFixedDelay(() -> {
            try {
                if (!ready) setup();
                if (ready) pollReturns();
            } catch (Throwable t) {
                CitizenStats.LOGGER.debug("Citizen Stats : suivi des absences", t);
            }
        }, 15, 30, TimeUnit.SECONDS);
    }

    public void stop() { timer.shutdownNow(); }

    /** Le joueur (compte Discord) est-il en absence justifiée ? */
    public boolean isAbsent(String discordId) {
        if (discordId == null) return false;
        store.lock.readLock().lock();
        try {
            return store.server.justified.containsKey(discordId);
        } finally {
            store.lock.readLock().unlock();
        }
    }

    // ------------------------------------------------------------------ mise en place

    /** Retrouve ou crée le grade Absent, le salon de retour et son message. */
    private synchronized void setup() throws DiscordDirectory.DiscordException {
        String[] c = discord.credentials();
        if (c == null) return;
        String guild = c[1];
        StatsConfig cfg = StatsConfig.get();
        if (botId == null) botId = discord.rest("GET", "/users/@me", null).getAsJsonObject().get("id").getAsString();

        String roleId = null;
        for (JsonElement el : discord.rest("GET", "/guilds/" + guild + "/roles", null).getAsJsonArray()) {
            JsonObject r = el.getAsJsonObject();
            if (r.get("name").getAsString().equalsIgnoreCase(cfg.absent_role_name)) roleId = r.get("id").getAsString();
        }
        try {
            if (roleId == null) {
                JsonObject body = new JsonObject();
                body.addProperty("name", cfg.absent_role_name);
                body.addProperty("color", 0x8d8679);
                body.addProperty("permissions", "0");
                body.addProperty("mentionable", false);
                roleId = discord.rest("POST", "/guilds/" + guild + "/roles", body).getAsJsonObject().get("id").getAsString();
                CitizenStats.LOGGER.info("Citizen Stats : grade Discord « {} » créé", cfg.absent_role_name);
            }
        } catch (DiscordDirectory.DiscordException e) {
            lastError = e.status == 403 ? "Le bot n'a pas la permission « Gérer les rôles »." : DiscordTickets.explain(e);
            throw e;
        }

        String channelId = null;
        for (JsonElement el : discord.rest("GET", "/guilds/" + guild + "/channels", null).getAsJsonArray()) {
            JsonObject ch = el.getAsJsonObject();
            if (ch.get("type").getAsInt() == 0 && ch.get("name").getAsString().equalsIgnoreCase(cfg.absent_return_channel)) channelId = ch.get("id").getAsString();
        }
        if (channelId == null) {
            JsonArray ow = new JsonArray();
            ow.add(overwrite(guild, 0, 0, VIEW));
            ow.add(overwrite(roleId, 0, VIEW | HISTORY | REACT, SEND));
            ow.add(overwrite(botId, 1, VIEW | SEND | HISTORY | REACT | MANAGE_CHANNELS, 0));
            JsonObject body = new JsonObject();
            body.addProperty("name", cfg.absent_return_channel);
            body.addProperty("type", 0);
            body.addProperty("topic", "Tu es de retour ? Clique sur ✅ pour retirer ton grade Absent.");
            body.add("permission_overwrites", ow);
            channelId = discord.rest("POST", "/guilds/" + guild + "/channels", body).getAsJsonObject().get("id").getAsString();
            CitizenStats.LOGGER.info("Citizen Stats : salon Discord « {} » créé", cfg.absent_return_channel);
        }

        String messageId;
        store.lock.readLock().lock();
        try {
            messageId = channelId.equals(store.server.returnChannelId) ? store.server.returnMessageId : "";
        } finally {
            store.lock.readLock().unlock();
        }
        boolean messageOk = false;
        if (!messageId.isEmpty()) {
            try {
                discord.rest("GET", "/channels/" + channelId + "/messages/" + messageId, null);
                messageOk = true;
            } catch (DiscordDirectory.DiscordException e) {
                if (e.status != 404) throw e;
            }
        }
        if (!messageOk) {
            JsonObject msg = new JsonObject();
            msg.addProperty("content", "**Tu es de retour sur Citizen ?**\nClique sur ✅ sous ce message : ton grade **"
                    + cfg.absent_role_name + "** sera retiré et tu pourras de nouveau te connecter au serveur.");
            messageId = discord.rest("POST", "/channels/" + channelId + "/messages", msg).getAsJsonObject().get("id").getAsString();
            discord.rest("PUT", "/channels/" + channelId + "/messages/" + messageId + "/reactions/" + CHECK + "/@me", null);
        }
        store.lock.writeLock().lock();
        try {
            store.server.absentRoleId = roleId;
            store.server.returnChannelId = channelId;
            store.server.returnMessageId = messageId;
        } finally {
            store.lock.writeLock().unlock();
        }
        store.saveAsync();
        lastError = "";
        ready = true;
    }

    // ------------------------------------------------------------------ retour du joueur

    /** Joueurs qui ont cliqué sur ✅ : grade retiré, absence terminée, réaction effacée. */
    private void pollReturns() throws DiscordDirectory.DiscordException {
        String[] c = discord.credentials();
        if (c == null) return;
        String channel, message, role;
        store.lock.readLock().lock();
        try {
            channel = store.server.returnChannelId;
            message = store.server.returnMessageId;
            role = store.server.absentRoleId;
        } finally {
            store.lock.readLock().unlock();
        }
        JsonElement users;
        try {
            users = discord.rest("GET", "/channels/" + channel + "/messages/" + message + "/reactions/" + CHECK + "?limit=100", null);
        } catch (DiscordDirectory.DiscordException e) {
            if (e.status == 404) ready = false;
            throw e;
        }
        if (users == null) return;
        for (JsonElement el : users.getAsJsonArray()) {
            String uid = el.getAsJsonObject().get("id").getAsString();
            if (uid.equals(botId)) continue;
            try {
                discord.rest("DELETE", "/guilds/" + c[1] + "/members/" + uid + "/roles/" + role, null);
            } catch (DiscordDirectory.DiscordException e) {
                if (e.status != 404) throw e;
            }
            String name = endAbsence(uid);
            try {
                discord.rest("DELETE", "/channels/" + channel + "/messages/" + message + "/reactions/" + CHECK + "/" + uid, null);
            } catch (DiscordDirectory.DiscordException ignored) { }
            if (name != null) CitizenStats.LOGGER.info("Citizen Stats : {} a signalé son retour (grade Absent retiré)", name);
        }
    }

    private String endAbsence(String discordId) {
        store.lock.writeLock().lock();
        try {
            JustifiedAbsence a = store.server.justified.remove(discordId);
            return a == null ? null : a.name;
        } finally {
            store.lock.writeLock().unlock();
        }
    }

    // ------------------------------------------------------------------ actions du staff

    /** Donne le grade Absent (bloquant, hors du thread serveur). */
    public void give(String discordId, String name, String returnDate, String reason) throws DiscordDirectory.DiscordException {
        if (!ready) setup();
        String[] c = discord.credentials();
        if (c == null) throw new DiscordDirectory.DiscordException(0, "Bot Discord non configuré dans Citizen Discord.");
        String role;
        store.lock.readLock().lock();
        try {
            role = store.server.absentRoleId;
        } finally {
            store.lock.readLock().unlock();
        }
        try {
            discord.rest("PUT", "/guilds/" + c[1] + "/members/" + discordId + "/roles/" + role, null);
        } catch (DiscordDirectory.DiscordException e) {
            if (e.status == 403) throw new DiscordDirectory.DiscordException(0, "Le bot n'a pas la permission « Gérer les rôles » (ou le grade Absent est au-dessus du sien).");
            throw e;
        }
        long now = System.currentTimeMillis();
        store.lock.writeLock().lock();
        try {
            JustifiedAbsence a = store.server.justified.computeIfAbsent(discordId, k -> new JustifiedAbsence());
            a.discordId = discordId;
            a.name = name;
            if (a.since <= 0) a.since = now;
            a.lastCheck = now;
            a.returnDate = returnDate == null ? "" : returnDate;
            a.reason = reason == null ? "" : reason;
            a.source = "panel";
        } finally {
            store.lock.writeLock().unlock();
        }
        store.saveAsync();
    }

    /** Retire le grade Absent (bloquant). */
    public void remove(String discordId) throws DiscordDirectory.DiscordException {
        String[] c = discord.credentials();
        String role;
        store.lock.readLock().lock();
        try {
            role = store.server.absentRoleId;
        } finally {
            store.lock.readLock().unlock();
        }
        if (c != null && !role.isEmpty()) {
            try {
                discord.rest("DELETE", "/guilds/" + c[1] + "/members/" + discordId + "/roles/" + role, null);
            } catch (DiscordDirectory.DiscordException e) {
                if (e.status == 403) throw new DiscordDirectory.DiscordException(0, "Le bot n'a pas la permission « Gérer les rôles ».");
                if (e.status != 404) throw e;
            }
        }
        endAbsence(discordId);
        store.saveAsync();
    }

    /**
     * Après chaque lecture des membres Discord : un grade Absent donné ou retiré à la main sur Discord
     * est repris dans le panel.
     */
    public void sync() {
        if (!discord.loaded()) return;
        String role;
        store.lock.readLock().lock();
        try {
            role = store.server.absentRoleId;
        } finally {
            store.lock.readLock().unlock();
        }
        if (role.isEmpty()) return;
        Set<String> withRole = new HashSet<>();
        for (DiscordDirectory.Member m : discord.members()) if (m.roles().contains(role)) withRole.add(m.id());
        long now = System.currentTimeMillis();
        boolean changed = false;
        store.lock.writeLock().lock();
        try {
            for (String id : withRole) {
                if (store.server.justified.containsKey(id)) continue;
                JustifiedAbsence a = new JustifiedAbsence();
                a.discordId = id;
                DiscordDirectory.Member m = discord.member(id);
                a.name = m == null ? id : m.display();
                a.since = now;
                a.lastCheck = now;
                a.source = "discord";
                store.server.justified.put(id, a);
                changed = true;
            }
            // Grade retiré à la main sur Discord (on laisse 10 minutes aux absences toutes récentes, la liste lue pouvant dater d'avant).
            // Ou membre parti du serveur Discord : son absence justifiée n'a plus lieu d'être.
            changed |= store.server.justified.values().removeIf(a -> discord.checked(a.discordId) && !withRole.contains(a.discordId)
                    && now - Math.max(a.since, a.lastCheck) > 10 * 60_000L);
        } finally {
            store.lock.writeLock().unlock();
        }
        if (changed) store.saveAsync();
    }

    /** Le staff a vérifié l'absence : nouvelle date de retour éventuelle, prochaine vérification dans absence_check_days jours. */
    public boolean checked(String discordId, String returnDate) {
        store.lock.writeLock().lock();
        try {
            JustifiedAbsence a = store.server.justified.get(discordId);
            if (a == null) return false;
            a.lastCheck = System.currentTimeMillis();
            if (returnDate != null) a.returnDate = returnDate;
        } finally {
            store.lock.writeLock().unlock();
        }
        store.saveAsync();
        return true;
    }

    private static JsonObject overwrite(String id, int type, long allow, long deny) {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("type", type);
        o.addProperty("allow", String.valueOf(allow));
        o.addProperty("deny", String.valueOf(deny));
        return o;
    }
}
