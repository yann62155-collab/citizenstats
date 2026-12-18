package fr.citizen.stats.track;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fr.citizen.stats.CitizenStats;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * Retrouve les dates des joueurs connus avant l'installation, à partir des fichiers tenus par Minecraft :
 * - dernière connexion : date d'écriture de playerdata/&lt;uuid&gt;.dat (enregistré à chaque déconnexion) ou des statistiques ;
 * - première trace : le plus ancien progrès (advancement) horodaté du joueur.
 */
public final class Backfill {
    private Backfill() { }

    private static final DateTimeFormatter ADV = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z");

    /** uuid → {première trace (0 si inconnue), dernière connexion (0 si inconnue)}. */
    public static Map<String, long[]> compute(Collection<String> uuids, Path playerData, Path stats, Path advancements) {
        Map<String, long[]> out = new HashMap<>();
        for (String uuid : uuids) {
            long last = Math.max(mtime(playerData.resolve(uuid + ".dat")), mtime(stats.resolve(uuid + ".json")));
            long first = earliestAdvancement(advancements.resolve(uuid + ".json"));
            if (first > 0 && last > 0 && first > last) first = last;
            if (first > 0 || last > 0) out.put(uuid, new long[]{first, last});
        }
        return out;
    }

    private static long mtime(Path f) {
        try {
            return Files.exists(f) ? Files.getLastModifiedTime(f).toMillis() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static long earliestAdvancement(Path f) {
        if (!Files.exists(f)) return 0;
        long min = Long.MAX_VALUE;
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
            for (Map.Entry<String, JsonElement> adv : root.entrySet()) {
                if (!adv.getValue().isJsonObject()) continue;
                JsonElement crit = adv.getValue().getAsJsonObject().get("criteria");
                if (crit == null || !crit.isJsonObject()) continue;
                for (Map.Entry<String, JsonElement> c : crit.getAsJsonObject().entrySet()) {
                    try {
                        long t = OffsetDateTime.parse(c.getValue().getAsString(), ADV).toInstant().toEpochMilli();
                        if (t > 0 && t < min) min = t;
                    } catch (Exception ignored) { }
                }
            }
        } catch (Exception e) {
            CitizenStats.LOGGER.debug("Citizen Stats : progrès illisibles {}", f.getFileName());
            return 0;
        }
        return min == Long.MAX_VALUE ? 0 : min;
    }
}
