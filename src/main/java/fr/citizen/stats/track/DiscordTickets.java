package fr.citizen.stats.track;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import fr.citizen.stats.StatsConfig;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Tickets d'absence non justifiée sur Discord : une catégorie dédiée (créée au besoin)
 * et un salon privé par joueur, visible par le joueur, le bot et les administrateurs du Discord.
 * Aucun rôle n'est utilisé, créé ni modifié.
 */
public final class DiscordTickets {
    private static final long VIEW = 1L << 10, SEND = 1L << 11, EMBED = 1L << 14, ATTACH = 1L << 15,
            HISTORY = 1L << 16, MANAGE_CHANNELS = 1L << 4;

    public record Result(String channelId, String url, boolean existing) { }

    private final DiscordDirectory discord;
    private volatile String botId;

    public DiscordTickets(DiscordDirectory discord) { this.discord = discord; }

    private String guild() throws DiscordDirectory.DiscordException {
        String[] c = discord.credentials();
        if (c == null) throw new DiscordDirectory.DiscordException(0, "Bot Discord non configuré dans Citizen Discord.");
        return c[1];
    }

    private String botId() throws DiscordDirectory.DiscordException {
        if (botId == null) botId = discord.rest("GET", "/users/@me", null).getAsJsonObject().get("id").getAsString();
        return botId;
    }

    /** Le salon existe-t-il encore ? (un ticket supprimé à la main sur Discord est oublié) */
    public boolean exists(String channelId) {
        try {
            discord.rest("GET", "/channels/" + channelId, null);
            return true;
        } catch (DiscordDirectory.DiscordException e) {
            return e.status != 404 && e.status != 403;
        }
    }

    public String url(String channelId) throws DiscordDirectory.DiscordException {
        return "https://discord.com/channels/" + guild() + "/" + channelId;
    }

    /** Ouvre le ticket (bloquant). */
    public Result open(String memberId, String pseudo, String message) throws DiscordDirectory.DiscordException {
        String guild = guild();
        String bot = botId();
        String categoryId = findOrCreateCategory(guild, bot);
        String name = "absence-" + slug(pseudo);

        JsonArray ow = new JsonArray();
        ow.add(overwrite(guild, 0, 0, VIEW));
        ow.add(overwrite(bot, 1, VIEW | SEND | EMBED | HISTORY | MANAGE_CHANNELS, 0));
        ow.add(overwrite(memberId, 1, VIEW | SEND | HISTORY | ATTACH | EMBED, 0));
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("type", 0);
        body.addProperty("parent_id", categoryId);
        body.addProperty("topic", "Absence non justifiée de " + pseudo);
        body.add("permission_overwrites", ow);
        JsonObject channel = discord.rest("POST", "/guilds/" + guild + "/channels", body).getAsJsonObject();
        String channelId = channel.get("id").getAsString();

        JsonObject msg = new JsonObject();
        msg.addProperty("content", message);
        JsonObject allowed = new JsonObject();
        JsonArray users = new JsonArray();
        users.add(memberId);
        allowed.add("users", users);
        msg.add("allowed_mentions", allowed);
        discord.rest("POST", "/channels/" + channelId + "/messages", msg);
        return new Result(channelId, url(channelId), false);
    }

    /** Ferme (supprime) le salon du ticket. */
    public void close(String channelId) throws DiscordDirectory.DiscordException {
        try {
            discord.rest("DELETE", "/channels/" + channelId, null);
        } catch (DiscordDirectory.DiscordException e) {
            if (e.status != 404) throw e;
        }
    }

    private String findOrCreateCategory(String guild, String bot) throws DiscordDirectory.DiscordException {
        String wanted = StatsConfig.get().absence_category;
        JsonElement list = discord.rest("GET", "/guilds/" + guild + "/channels", null);
        for (JsonElement el : list.getAsJsonArray()) {
            JsonObject c = el.getAsJsonObject();
            if (c.get("type").getAsInt() == 4 && c.get("name").getAsString().equalsIgnoreCase(wanted)) return c.get("id").getAsString();
        }
        JsonArray ow = new JsonArray();
        ow.add(overwrite(guild, 0, 0, VIEW));
        ow.add(overwrite(bot, 1, VIEW | SEND | EMBED | HISTORY | MANAGE_CHANNELS, 0));
        JsonObject body = new JsonObject();
        body.addProperty("name", wanted);
        body.addProperty("type", 4);
        body.add("permission_overwrites", ow);
        return discord.rest("POST", "/guilds/" + guild + "/channels", body).getAsJsonObject().get("id").getAsString();
    }

    private static JsonObject overwrite(String id, int type, long allow, long deny) {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("type", type);
        o.addProperty("allow", String.valueOf(allow));
        o.addProperty("deny", String.valueOf(deny));
        return o;
    }

    private static String slug(String s) {
        String n = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        n = n.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-").replaceAll("-+", "-").replaceAll("^-|-$", "");
        return n.isEmpty() ? "joueur" : n.length() > 80 ? n.substring(0, 80) : n;
    }

    /** Message d'erreur lisible pour le staff. */
    public static String explain(DiscordDirectory.DiscordException e) {
        return switch (e.status) {
            case 403 -> "Le bot Discord n'a pas la permission « Gérer les salons » (ou de voir ce membre).";
            case 404 -> "Membre ou serveur Discord introuvable.";
            case 0 -> e.getMessage();
            default -> "Discord a refusé la demande (code " + e.status + ").";
        };
    }
}
