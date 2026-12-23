package fr.citizen.stats.track;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fr.citizen.stats.CitizenStats;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Factions et membres de Citizen Factions (world/citizenfactions/factions.json), en lecture seule. */
public final class FactionSource {
    public record Member(String uuid, String name, String gradeId, String gradeName, int gradeRank, long joinedAt) { }

    public record Faction(String id, String name, List<Member> members) { }

    private final Path file;
    private volatile List<Faction> factions = List.of();
    private long mtime = -1;

    public FactionSource(Path worldRoot) { this.file = worldRoot.resolve("citizenfactions").resolve("factions.json"); }

    public List<Faction> factions() { return factions; }

    public void reload() {
        long mt;
        try {
            mt = Files.exists(file) ? Files.getLastModifiedTime(file).toMillis() : 0;
        } catch (Exception e) {
            return;
        }
        if (mt == mtime) return;
        mtime = mt;
        if (mt == 0) {
            factions = List.of();
            return;
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            Map<String, String> names = new LinkedHashMap<>();
            Map<String, Map<String, String>> grades = new LinkedHashMap<>();
            Map<String, Map<String, Integer>> ranks = new LinkedHashMap<>();
            Map<String, List<Member>> members = new LinkedHashMap<>();
            if (root.has("factions")) {
                for (JsonElement el : root.getAsJsonArray("factions")) {
                    JsonObject f = el.getAsJsonObject();
                    String id = str(f, "id");
                    names.put(id, str(f, "name"));
                    Map<String, String> g = new LinkedHashMap<>();
                    Map<String, Integer> r = new LinkedHashMap<>();
                    if (f.has("grades")) {
                        int i = 0;
                        for (JsonElement ge : f.getAsJsonArray("grades")) {
                            JsonObject go = ge.getAsJsonObject();
                            g.put(str(go, "id").toLowerCase(), str(go, "name"));
                            r.put(str(go, "id").toLowerCase(), i++);
                        }
                    }
                    grades.put(id, g);
                    ranks.put(id, r);
                    members.put(id, new ArrayList<>());
                }
            }
            if (root.has("members")) {
                for (JsonElement el : root.getAsJsonArray("members")) {
                    JsonObject m = el.getAsJsonObject();
                    String fid = str(m, "faction");
                    if (!members.containsKey(fid)) continue;
                    String gid = str(m, "grade").toLowerCase();
                    members.get(fid).add(new Member(str(m, "uuid"), str(m, "name"), gid,
                            grades.get(fid).getOrDefault(gid, gid), ranks.get(fid).getOrDefault(gid, 99),
                            m.has("joined") ? m.get("joined").getAsLong() : 0));
                }
            }
            List<Faction> out = new ArrayList<>();
            names.forEach((id, name) -> out.add(new Faction(id, name, List.copyOf(members.get(id)))));
            factions = List.copyOf(out);
        } catch (Exception e) {
            CitizenStats.LOGGER.warn("Citizen Stats : factions.json de Citizen Factions illisible pour l'instant");
        }
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }
}
