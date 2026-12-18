package fr.citizen.stats.track;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Statistiques déjà enregistrées par Minecraft (world/stats/&lt;uuid&gt;.json).
 * Elles couvrent tout l'historique du joueur, y compris avant l'installation de CitizenStats.
 */
public final class VanillaStats {
    public long playTicks;
    public long deaths;
    public long playerKills;
    public long mobKills;
    /** Dégâts en dixièmes de point de vie (format vanilla). */
    public long damageDealt;
    public long damageTaken;
    public long mined;
    public long placed;
    public long crafted;
    public long pickedUp;
    public long used;
    public long jumps;
    /** Distances en centimètres. */
    public long walkCm;
    public long horseCm;
    public long boatCm;
    public long flyCm;
    public long swimCm;
    public long otherCm;

    public long totalCm() { return walkCm + horseCm + boatCm + flyCm + swimCm + otherCm; }

    public long playMs() { return playTicks * 50L; }

    public static VanillaStats read(Path file) throws Exception {
        JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        VanillaStats v = new VanillaStats();
        JsonObject stats = root.has("stats") ? root.getAsJsonObject("stats") : new JsonObject();
        JsonObject custom = obj(stats, "minecraft:custom");
        v.playTicks = get(custom, "minecraft:play_time");
        if (v.playTicks == 0) v.playTicks = get(custom, "minecraft:play_one_minute");
        v.deaths = get(custom, "minecraft:deaths");
        v.playerKills = get(custom, "minecraft:player_kills");
        v.mobKills = get(custom, "minecraft:mob_kills");
        v.damageDealt = get(custom, "minecraft:damage_dealt");
        v.damageTaken = get(custom, "minecraft:damage_taken");
        v.jumps = get(custom, "minecraft:jump");
        v.walkCm = get(custom, "minecraft:walk_one_cm") + get(custom, "minecraft:sprint_one_cm") + get(custom, "minecraft:crouch_one_cm");
        v.horseCm = get(custom, "minecraft:horse_one_cm");
        v.boatCm = get(custom, "minecraft:boat_one_cm");
        v.flyCm = get(custom, "minecraft:fly_one_cm") + get(custom, "minecraft:aviate_one_cm");
        v.swimCm = get(custom, "minecraft:swim_one_cm");
        v.otherCm = get(custom, "minecraft:climb_one_cm") + get(custom, "minecraft:fall_one_cm")
                + get(custom, "minecraft:minecart_one_cm") + get(custom, "minecraft:pig_one_cm")
                + get(custom, "minecraft:strider_one_cm") + get(custom, "minecraft:walk_on_water_one_cm")
                + get(custom, "minecraft:walk_under_water_one_cm");
        v.mined = sum(obj(stats, "minecraft:mined"));
        v.crafted = sum(obj(stats, "minecraft:crafted"));
        v.pickedUp = sum(obj(stats, "minecraft:picked_up"));
        JsonObject used = obj(stats, "minecraft:used");
        v.used = sum(used);
        // Un bloc « utilisé » est un bloc posé : on ne garde que les objets qui sont des blocs.
        for (Map.Entry<String, JsonElement> e : used.entrySet()) {
            ResourceLocation id = ResourceLocation.tryParse(e.getKey());
            if (id == null) continue;
            Item item = BuiltInRegistries.ITEM.get(id);
            if (item instanceof BlockItem) v.placed += num(e.getValue());
        }
        return v;
    }

    private static JsonObject obj(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }

    private static long get(JsonObject o, String key) { return num(o.get(key)); }

    private static long num(JsonElement e) {
        try {
            return e == null ? 0 : e.getAsLong();
        } catch (Exception ex) {
            return 0;
        }
    }

    private static long sum(JsonObject o) {
        long s = 0;
        for (Map.Entry<String, JsonElement> e : o.entrySet()) s += num(e.getValue());
        return s;
    }
}
