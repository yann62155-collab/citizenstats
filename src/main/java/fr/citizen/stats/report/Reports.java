package fr.citizen.stats.report;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import fr.citizen.stats.StatsConfig;
import fr.citizen.stats.Time;
import fr.citizen.stats.api.CitizenStatsApi;
import fr.citizen.stats.data.DayRecord;
import fr.citizen.stats.data.PlayerRecord;
import fr.citizen.stats.data.StatsStore;
import fr.citizen.stats.track.VanillaStats;
import fr.citizen.stats.track.VanillaStatsCache;
import fr.citizen.stats.track.WhitelistSource;
import fr.citizen.stats.track.FactionSource;
import fr.citizen.stats.track.DiscordDirectory;
import fr.citizen.stats.data.GroupMember;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * Calcul des rapports à partir des données enregistrées. Appelé sous verrou en lecture.
 * Aucune valeur n'est inventée : en l'absence de données, la valeur est null.
 */
public final class Reports {
    private final StatsStore store;
    private final VanillaStatsCache vanilla;
    private final WhitelistSource whitelist;
    private final FactionSource factionSource;
    private final DiscordDirectory directory;

    public Reports(StatsStore store, VanillaStatsCache vanilla, WhitelistSource whitelist, FactionSource factions, DiscordDirectory directory) {
        this.store = store;
        this.vanilla = vanilla;
        this.whitelist = whitelist;
        this.factionSource = factions;
        this.directory = directory;
    }

    /** Joueur affiché sur le site : toujours whitelisté (les joueurs retirés de la whitelist disparaissent des listes). */
    public boolean listed(PlayerRecord p) { return whitelist.isWhitelisted(p) && !leftDiscord(whitelist.discordOf(p.name)); }

    /**
     * Le compte Discord lié n'est plus membre du serveur Discord. Décidé seulement quand la liste des membres
     * a été lue avec succès, pour ne jamais masquer tout le monde si Discord ne répond pas.
     */
    private boolean leftDiscord(String discordId) {
        return discordId != null && !discordId.isEmpty() && directory.loaded() && directory.checked(discordId) && directory.member(discordId) == null;
    }

    /** Joueurs whitelistés dont le compte Discord a quitté le serveur Discord (staff). */
    public JsonArray leftDiscordList() {
        JsonArray arr = new JsonArray();
        if (!directory.loaded()) return arr;
        List<PlayerRecord> list = new ArrayList<>();
        for (PlayerRecord p : store.players()) {
            if (whitelist.isWhitelisted(p) && leftDiscord(whitelist.discordOf(p.name))) list.add(p);
        }
        list.sort(Comparator.comparing(p -> p.name.toLowerCase()));
        for (PlayerRecord p : list) {
            JsonObject e = new JsonObject();
            e.addProperty("name", p.name);
            e.addProperty("uuid", p.uuid);
            e.addProperty("discordId", whitelist.discordOf(p.name));
            e.addProperty("lastSeen", p.lastSeen);
            e.addProperty("online", p.online);
            arr.add(e);
        }
        return arr;
    }

    private List<PlayerRecord> members() {
        List<PlayerRecord> out = new ArrayList<>();
        for (PlayerRecord p : store.players()) if (listed(p)) out.add(p);
        return out;
    }

    private LocalDate trackStart() { return Time.date(store.server.trackingStart); }

    private static double r2(double v) { return Math.round(v * 100.0) / 100.0; }

    private String name(String uuid) {
        PlayerRecord p = store.player(uuid);
        return p == null || p.name.isEmpty() ? uuid.substring(0, 8) : p.name;
    }

    /** "futur", "non_suivi", "hors_ligne", "vide" ou "actif". */
    public String dayState(LocalDate d) {
        LocalDate today = Time.today();
        if (d.isAfter(today)) return "futur";
        if (d.isBefore(trackStart())) return "non_suivi";
        DayRecord r = store.day(d);
        if (r == null || !r.online()) return "hors_ligne";
        return r.players.isEmpty() ? "vide" : "actif";
    }

    // ================================================================== méta

    public JsonObject meta() {
        JsonObject o = new JsonObject();
        o.addProperty("trackingStart", store.server.trackingStart);
        o.addProperty("today", Time.today().toString());
        o.addProperty("now", System.currentTimeMillis());
        o.addProperty("online", store.onlineNow);
        JsonArray years = new JsonArray();
        for (int y = trackStart().getYear(); y <= Time.today().getYear(); y++) years.add(y);
        o.add("years", years);
        JsonArray lv = new JsonArray();
        for (int v : StatsConfig.get().calendar_levels) lv.add(v);
        o.add("calendarLevels", lv);
        return o;
    }

    // ================================================================== vue globale

    public JsonObject overview() {
        JsonObject o = new JsonObject();
        long now = System.currentTimeMillis();
        int registered = 0, joined = 0, active7 = 0, active30 = 0;
        long trackedConnections = 0;
        long playMs = 0, deaths = 0, kills = 0, mobs = 0, mined = 0, placed = 0, cm = 0, bosses = 0;
        PlayerRecord mostActive = null, mostPlay = null, mostKills = null, mostBoss = null, mostMined = null;
        Activity mostActiveA = null;
        for (PlayerRecord p : store.players()) {
            VanillaStats v = vanilla.get(p.uuid);
            if (!listed(p)) {
                bosses += p.bossKills;
                if (v != null) {
                    playMs += v.playMs();
                    deaths += v.deaths;
                    kills += v.playerKills;
                    mobs += v.mobKills;
                    mined += v.mined;
                    placed += v.placed;
                    cm += v.totalCm();
                }
                continue;
            }
            registered++;
            if (p.firstSeen > 0 || v != null) joined++;
            Activity a = Activity.of(p, store.server.trackingStart);
            if (a.activeDays7 > 0) active7++;
            if (a.activeDays30 > 0) active30++;
            trackedConnections += p.connections;
            bosses += p.bossKills;
            if (p.bossKills > 0 && (mostBoss == null || p.bossKills > mostBoss.bossKills)) mostBoss = p;
            if (a.activeDays30 > 0 && (mostActiveA == null || a.activeDays30 > mostActiveA.activeDays30
                    || (a.activeDays30 == mostActiveA.activeDays30 && a.play30 > mostActiveA.play30))) {
                mostActive = p;
                mostActiveA = a;
            }
            if (v == null) continue;
            playMs += v.playMs();
            deaths += v.deaths;
            kills += v.playerKills;
            mobs += v.mobKills;
            mined += v.mined;
            placed += v.placed;
            cm += v.totalCm();
            if (v.playTicks > 0 && (mostPlay == null || v.playTicks > vanilla.get(mostPlay.uuid).playTicks)) mostPlay = p;
            if (v.playerKills > 0 && (mostKills == null || v.playerKills > vanilla.get(mostKills.uuid).playerKills)) mostKills = p;
            if (v.mined > 0 && (mostMined == null || v.mined > vanilla.get(mostMined.uuid).mined)) mostMined = p;
        }
        o.addProperty("registered", registered);
        o.addProperty("online", store.onlineNow);
        o.addProperty("joined", joined);
        o.addProperty("active7", active7);
        o.addProperty("active30", active30);
        o.addProperty("recordConcurrent", store.server.recordConcurrent);
        o.addProperty("recordAt", store.server.recordAt);
        o.addProperty("playMs", playMs);
        o.addProperty("connections", store.server.totalConnections);
        o.addProperty("trackedConnections", trackedConnections);
        o.addProperty("deaths", deaths);
        o.addProperty("kills", kills);
        o.addProperty("mobKills", mobs);
        o.addProperty("bossKills", bosses);
        o.addProperty("mined", mined);
        o.addProperty("placed", placed);
        o.addProperty("distanceCm", cm);
        o.addProperty("vanillaRefresh", vanilla.lastRefresh);
        o.addProperty("whitelistSource", whitelist.sourceLabel());
        JsonObject tops = new JsonObject();
        tops.add("mostActive", top(mostActive, mostActiveA == null ? 0 : mostActiveA.activeDays30, "jours"));
        tops.add("mostPlay", top(mostPlay, mostPlay == null ? 0 : vanilla.get(mostPlay.uuid).playMs(), "ms"));
        tops.add("mostKills", top(mostKills, mostKills == null ? 0 : vanilla.get(mostKills.uuid).playerKills, "n"));
        tops.add("mostBoss", top(mostBoss, mostBoss == null ? 0 : mostBoss.bossKills, "n"));
        tops.add("mostMined", top(mostMined, mostMined == null ? 0 : vanilla.get(mostMined.uuid).mined, "n"));
        o.add("tops", tops);
        // 14 derniers jours pour le graphique d'accueil
        JsonArray recent = new JsonArray();
        LocalDate today = Time.today();
        for (int i = 13; i >= 0; i--) recent.add(dayLine(today.minusDays(i), false));
        o.add("recent", recent);
        o.addProperty("generatedAt", now);
        return o;
    }

    private JsonObject top(PlayerRecord p, long value, String unit) {
        JsonObject o = new JsonObject();
        if (p == null) return o;
        o.addProperty("name", p.name);
        o.addProperty("value", value);
        o.addProperty("unit", unit);
        return o;
    }

    // ================================================================== classements

    public JsonObject leaderboards(YearMonth month) {
        JsonObject o = new JsonObject();
        LocalDate today = Time.today();
        YearMonth ym = month == null ? YearMonth.from(today) : month;
        LocalDate ws = Time.weekStart(today);
        Map<String, Activity> acts = new HashMap<>();
        for (PlayerRecord p : members()) acts.put(p.uuid, Activity.of(p, store.server.trackingStart));

        o.add("actifs", board("Les plus actifs (jours joués sur 30 jours)", "jours", p -> acts.get(p.uuid).activeDays30, p -> acts.get(p.uuid).play30));
        o.add("tempsDeJeu", board("Temps de jeu total", "ms", p -> vs(p).playMs(), null));
        o.add("kills", board("Joueurs vaincus (PvP)", "n", p -> vs(p).playerKills, null));
        o.add("monstres", board("Monstres tués", "n", p -> vs(p).mobKills, null));
        o.add("boss", board("Boss vaincus", "n", p -> p.bossKills, null));
        o.add("mineurs", board("Blocs minés", "n", p -> vs(p).mined, null));
        o.add("batisseurs", board("Blocs posés", "n", p -> vs(p).placed, null));
        o.add("explorateurs", board("Distance parcourue", "cm", p -> vs(p).totalCm(), null));
        String mk = ym.toString();
        o.add("mois", board("Temps de jeu – " + Time.monthName(ym), "ms", p -> p.monthly.getOrDefault(mk, 0L), null));
        o.add("semaine", board("Temps de jeu – semaine du " + ws.getDayOfMonth() + "/" + ws.getMonthValue(), "ms", p -> {
            long s = 0;
            for (LocalDate d = ws; !d.isAfter(today); d = d.plusDays(1)) s += p.daily(d.toString());
            return s;
        }, null));
        o.addProperty("month", mk);
        return o;
    }

    private static final VanillaStats EMPTY = new VanillaStats();

    private VanillaStats vs(PlayerRecord p) {
        VanillaStats v = vanilla.get(p.uuid);
        return v == null ? EMPTY : v;
    }

    private JsonObject board(String title, String unit, ToLongFunction<PlayerRecord> value, ToLongFunction<PlayerRecord> tie) {
        List<PlayerRecord> list = new ArrayList<>();
        for (PlayerRecord p : members()) if (value.applyAsLong(p) > 0 && !p.name.isEmpty()) list.add(p);
        Comparator<PlayerRecord> c = Comparator.comparingLong(value).reversed();
        if (tie != null) c = c.thenComparing(Comparator.comparingLong(tie).reversed());
        list.sort(c.thenComparing(p -> p.name.toLowerCase()));
        JsonObject o = new JsonObject();
        o.addProperty("title", title);
        o.addProperty("unit", unit);
        JsonArray arr = new JsonArray();
        for (int i = 0; i < Math.min(10, list.size()); i++) {
            JsonObject e = new JsonObject();
            e.addProperty("rank", i + 1);
            e.addProperty("name", list.get(i).name);
            e.addProperty("value", value.applyAsLong(list.get(i)));
            arr.add(e);
        }
        o.add("entries", arr);
        return o;
    }

    // ================================================================== journées

    private JsonObject dayLine(LocalDate d, boolean withHours) {
        JsonObject o = new JsonObject();
        o.addProperty("date", d.toString());
        o.addProperty("weekday", Time.dayName(d.getDayOfWeek()));
        o.addProperty("state", dayState(d));
        DayRecord r = store.day(d);
        if (r == null || !r.online()) return o;
        o.addProperty("unique", r.players.size());
        o.addProperty("connections", r.connections);
        o.addProperty("disconnections", r.disconnections);
        o.addProperty("newPlayers", r.newPlayers);
        o.addProperty("returns", r.returns);
        o.addProperty("playMs", r.playMs);
        o.addProperty("avgConcurrent", r2(r.averageConcurrent()));
        o.addProperty("maxConcurrent", r.maxConcurrent);
        int ph = r.peakHour();
        if (ph >= 0) o.addProperty("peakHour", ph); else o.add("peakHour", JsonNull.INSTANCE);
        o.addProperty("uptimeMinutes", r.uptimeMinutes);
        if (withHours) o.add("hours", hoursArray(List.of(r)));
        return o;
    }

    public JsonObject day(LocalDate d, boolean staff) {
        JsonObject o = dayLine(d, true);
        DayRecord r = store.day(d);
        if (staff && r != null) {
            JsonArray names = new JsonArray();
            r.players.stream().map(this::name).sorted(String.CASE_INSENSITIVE_ORDER).forEach(names::add);
            o.add("players", names);
        }
        return o;
    }

    public JsonObject calendar(YearMonth ym) {
        JsonObject o = new JsonObject();
        o.addProperty("month", ym.toString());
        o.addProperty("label", Time.monthName(ym));
        o.addProperty("firstWeekday", ym.atDay(1).getDayOfWeek().getValue());
        JsonArray days = new JsonArray();
        List<Integer> lv = StatsConfig.get().calendar_levels;
        for (int i = 1; i <= ym.lengthOfMonth(); i++) {
            LocalDate d = ym.atDay(i);
            JsonObject line = dayLine(d, false);
            String state = line.get("state").getAsString();
            String level = state;
            if (state.equals("actif")) {
                int n = line.get("unique").getAsInt();
                level = n >= lv.get(3) ? "tres_forte" : n >= lv.get(2) ? "bonne" : n >= lv.get(1) ? "faible" : "tres_faible";
            }
            line.addProperty("level", level);
            days.add(line);
        }
        o.add("days", days);
        return o;
    }

    // ================================================================== heures

    private JsonArray hoursArray(List<DayRecord> list) {
        JsonArray arr = new JsonArray();
        for (int h = 0; h < 24; h++) {
            long pm = 0, up = 0, conn = 0;
            int max = 0;
            for (DayRecord r : list) {
                pm += r.hourPlayerMinutes[h];
                up += r.hourUptime[h];
                conn += r.hourConnections[h];
                max = Math.max(max, r.hourMax[h]);
            }
            JsonObject e = new JsonObject();
            e.addProperty("hour", h);
            if (up > 0) e.addProperty("avg", r2((double) pm / up)); else e.add("avg", JsonNull.INSTANCE);
            e.addProperty("connections", conn);
            e.addProperty("max", max);
            e.addProperty("uptimeMinutes", up);
            arr.add(e);
        }
        return arr;
    }

    private List<DayRecord> records(LocalDate from, LocalDate to) {
        List<DayRecord> out = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            DayRecord r = store.day(d);
            if (r != null && r.online()) out.add(r);
        }
        return out;
    }

    /** period : "jour", "semaine" ou "mois". */
    public JsonObject hours(String period, LocalDate ref) {
        LocalDate from, to;
        String label;
        switch (period) {
            case "jour" -> { from = ref; to = ref; label = "Journée du " + ref; }
            case "semaine" -> { from = Time.weekStart(ref); to = from.plusDays(6); label = "Semaine du " + from; }
            default -> {
                YearMonth ym = YearMonth.from(ref);
                from = ym.atDay(1);
                to = ym.atEndOfMonth();
                label = Time.monthName(ym);
                period = "mois";
            }
        }
        List<DayRecord> list = records(from, to);
        JsonObject o = new JsonObject();
        o.addProperty("period", period);
        o.addProperty("label", label);
        o.addProperty("from", from.toString());
        o.addProperty("to", to.toString());
        o.addProperty("daysWithData", list.size());
        JsonArray hours = hoursArray(list);
        o.add("hours", hours);
        if (list.isEmpty()) return o;
        long pm = 0, up = 0;
        int best = -1, worst = -1;
        double bestV = -1, worstV = Double.MAX_VALUE;
        for (int h = 0; h < 24; h++) {
            JsonObject e = hours.get(h).getAsJsonObject();
            if (e.get("avg").isJsonNull()) continue;
            double v = e.get("avg").getAsDouble();
            if (v > bestV) { bestV = v; best = h; }
            if (v < worstV) { worstV = v; worst = h; }
        }
        for (DayRecord r : list) { pm += r.playerMinutes(); up += r.uptimeMinutes; }
        double mean = up == 0 ? 0 : (double) pm / up;
        o.addProperty("mostHour", best);
        o.addProperty("leastHour", worst);
        o.addProperty("avgPerHour", r2(mean));
        JsonArray high = new JsonArray(), low = new JsonArray();
        for (int h = 0; h < 24; h++) {
            JsonObject e = hours.get(h).getAsJsonObject();
            if (e.get("avg").isJsonNull() || mean <= 0) continue;
            double v = e.get("avg").getAsDouble();
            if (v >= mean * 1.25) high.add(h);
            else if (v <= mean * 0.5) low.add(h);
        }
        o.add("highHours", high);
        o.add("lowHours", low);
        return o;
    }

    // ================================================================== semaine

    public JsonObject week(LocalDate ref) {
        LocalDate from = Time.weekStart(ref);
        JsonObject o = periodSummary(from, from.plusDays(6));
        o.addProperty("label", "Semaine du " + from.getDayOfMonth() + "/" + from.getMonthValue() + " au " + from.plusDays(6).getDayOfMonth() + "/" + from.plusDays(6).getMonthValue() + "/" + from.plusDays(6).getYear());
        JsonObject prev = periodSummary(from.minusDays(7), from.minusDays(1));
        o.addProperty("previousFrom", from.minusDays(7).toString());
        JsonObject evo = new JsonObject();
        evo.add("unique", pct(o, prev, "unique"));
        evo.add("connections", pct(o, prev, "connections"));
        evo.add("playMs", pct(o, prev, "playMs"));
        evo.add("avgDailyUnique", pct(o, prev, "avgDailyUnique"));
        o.add("evolution", evo);
        o.add("previous", prev);
        JsonArray peaks = new JsonArray();
        JsonObject hrs = hours("semaine", from);
        List<JsonObject> hl = new ArrayList<>();
        for (var e : hrs.getAsJsonArray("hours")) if (!e.getAsJsonObject().get("avg").isJsonNull()) hl.add(e.getAsJsonObject());
        hl.sort((a, b) -> Double.compare(b.get("avg").getAsDouble(), a.get("avg").getAsDouble()));
        for (int i = 0; i < Math.min(3, hl.size()); i++) if (hl.get(i).get("avg").getAsDouble() > 0) peaks.add(hl.get(i).get("hour").getAsInt());
        o.add("peakHours", peaks);
        return o;
    }

    /** Résumé commun (semaine, mois) entre deux dates incluses. */
    private JsonObject periodSummary(LocalDate from, LocalDate to) {
        JsonObject o = new JsonObject();
        o.addProperty("from", from.toString());
        o.addProperty("to", to.toString());
        Set<String> unique = new HashSet<>();
        long conn = 0, play = 0, pm = 0, up = 0, sumDailyUnique = 0;
        int onlineDays = 0, record = 0;
        String recordDay = null;
        JsonObject most = null, least = null;
        JsonArray days = new JsonArray();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            JsonObject line = dayLine(d, false);
            days.add(line);
            DayRecord r = store.day(d);
            if (r == null || !r.online()) continue;
            onlineDays++;
            unique.addAll(r.players);
            conn += r.connections;
            play += r.playMs;
            pm += r.playerMinutes();
            up += r.uptimeMinutes;
            sumDailyUnique += r.players.size();
            if (r.maxConcurrent > record) { record = r.maxConcurrent; recordDay = r.date; }
            if (most == null || r.players.size() > most.get("unique").getAsInt()
                    || (r.players.size() == most.get("unique").getAsInt() && r.playMs > most.get("playMs").getAsLong())) most = line;
            if (least == null || r.players.size() < least.get("unique").getAsInt()
                    || (r.players.size() == least.get("unique").getAsInt() && r.playMs < least.get("playMs").getAsLong())) least = line;
        }
        o.add("days", days);
        o.addProperty("onlineDays", onlineDays);
        if (onlineDays == 0) {
            o.addProperty("noData", true);
            return o;
        }
        o.addProperty("unique", unique.size());
        o.addProperty("connections", conn);
        o.addProperty("playMs", play);
        o.addProperty("avgDailyUnique", r2((double) sumDailyUnique / onlineDays));
        o.addProperty("avgConcurrent", r2(up == 0 ? 0 : (double) pm / up));
        o.addProperty("recordConcurrent", record);
        if (recordDay != null) o.addProperty("recordDay", recordDay);
        o.add("mostDay", most);
        o.add("leastDay", least);
        return o;
    }

    private static com.google.gson.JsonElement pct(JsonObject cur, JsonObject prev, String key) {
        if (!cur.has(key) || !prev.has(key)) return JsonNull.INSTANCE;
        double a = cur.get(key).getAsDouble(), b = prev.get(key).getAsDouble();
        if (b == 0) return JsonNull.INSTANCE;
        return new com.google.gson.JsonPrimitive(r2((a - b) / b * 100.0));
    }

    // ================================================================== mois

    public JsonObject month(YearMonth ym) {
        LocalDate from = ym.atDay(1), to = ym.atEndOfMonth();
        JsonObject o = periodSummary(from, to);
        o.addProperty("month", ym.toString());
        o.addProperty("label", Time.monthName(ym));
        StatsConfig cfg = StatsConfig.get();
        List<JsonObject> online = new ArrayList<>();
        JsonArray zero = new JsonArray(), lowDays = new JsonArray(), offline = new JsonArray();
        int activeDays = 0, emptyDays = 0;
        for (var el : o.getAsJsonArray("days")) {
            JsonObject d = el.getAsJsonObject();
            String st = d.get("state").getAsString();
            switch (st) {
                case "actif" -> {
                    activeDays++;
                    online.add(d);
                    int n = d.get("unique").getAsInt();
                    if (n <= cfg.low_day_max_players) lowDays.add(d.get("date").getAsString());
                }
                case "vide" -> { emptyDays++; online.add(d); zero.add(d.get("date").getAsString()); }
                case "hors_ligne" -> offline.add(d.get("date").getAsString());
                default -> { }
            }
        }
        o.addProperty("activeDays", activeDays);
        o.addProperty("inactiveDays", emptyDays);
        o.add("emptyDays", zero);
        o.add("lowDays", lowDays);
        o.addProperty("lowDayMax", cfg.low_day_max_players);
        o.add("offlineDays", offline);
        Comparator<JsonObject> byActivity = Comparator.<JsonObject>comparingInt(d -> d.get("unique").getAsInt())
                .thenComparingLong(d -> d.get("playMs").getAsLong());
        List<JsonObject> sorted = new ArrayList<>(online);
        sorted.sort(byActivity.reversed());
        JsonArray top = new JsonArray();
        for (int i = 0; i < Math.min(10, sorted.size()); i++) if (sorted.get(i).get("unique").getAsInt() > 0) top.add(sorted.get(i));
        o.add("topDays", top);
        sorted.sort(byActivity);
        JsonArray bottom = new JsonArray();
        for (int i = 0; i < Math.min(10, sorted.size()); i++) bottom.add(sorted.get(i));
        o.add("bottomDays", bottom);
        if (o.has("noData")) return o;

        // Jour de la semaine : moyenne de joueurs uniques sur les jours où le serveur était en ligne.
        double[] sum = new double[8];
        int[] cnt = new int[8];
        for (JsonObject d : online) {
            int dow = LocalDate.parse(d.get("date").getAsString()).getDayOfWeek().getValue();
            sum[dow] += d.get("unique").getAsInt();
            cnt[dow]++;
        }
        int bestD = -1, worstD = -1;
        double bv = -1, wv = Double.MAX_VALUE;
        JsonArray weekdays = new JsonArray();
        for (int i = 1; i <= 7; i++) {
            JsonObject w = new JsonObject();
            w.addProperty("day", Time.dayName(DayOfWeek.of(i)));
            if (cnt[i] == 0) { w.add("avg", JsonNull.INSTANCE); weekdays.add(w); continue; }
            double v = sum[i] / cnt[i];
            w.addProperty("avg", r2(v));
            weekdays.add(w);
            if (v > bv) { bv = v; bestD = i; }
            if (v < wv) { wv = v; worstD = i; }
        }
        o.add("weekdays", weekdays);
        if (bestD > 0) o.addProperty("bestWeekday", Time.dayName(DayOfWeek.of(bestD)));
        if (worstD > 0) o.addProperty("worstWeekday", Time.dayName(DayOfWeek.of(worstD)));
        JsonObject hrs = hours("mois", from);
        if (hrs.has("mostHour")) o.addProperty("peakHour", hrs.get("mostHour").getAsInt());

        String mk = ym.toString();
        PlayerRecord best = null;
        int newPlayers = 0, returns = 0;
        for (DayRecord r : records(from, to)) { newPlayers += r.newPlayers; returns += r.returns; }
        for (PlayerRecord p : store.players()) {
            long v = p.monthly.getOrDefault(mk, 0L);
            if (v > 0 && (best == null || v > best.monthly.getOrDefault(mk, 0L))) best = p;
        }
        if (best != null) {
            JsonObject b = new JsonObject();
            b.addProperty("name", best.name);
            b.addProperty("playMs", best.monthly.getOrDefault(mk, 0L));
            o.add("mostActivePlayer", b);
        }
        int unique = o.get("unique").getAsInt();
        if (unique > 0) o.addProperty("avgPlayPerPlayer", o.get("playMs").getAsLong() / unique);
        o.addProperty("newPlayers", newPlayers);
        o.addProperty("returns", returns);
        Integer activePlayers = monthlyActivePlayers(ym);
        if (activePlayers != null) o.addProperty("activePlayers", activePlayers);
        o.addProperty("activeMinDays", cfg.monthly_active_min_days);
        return o;
    }

    /** Joueurs ayant joué au moins N jours dans le mois, ou null si le détail journalier n'est plus conservé. */
    private Integer monthlyActivePlayers(YearMonth ym) {
        LocalDate oldest = Time.today().minusDays(Math.max(31, StatsConfig.get().player_daily_retention_days));
        if (ym.atDay(1).isBefore(oldest)) return null;
        int min = StatsConfig.get().monthly_active_min_days, n = 0;
        String prefix = ym.toString();
        for (PlayerRecord p : store.players()) {
            int days = 0;
            for (var e : p.daily.subMap(prefix + "-01", true, prefix + "-31", true).entrySet()) if (e.getValue() > 0) days++;
            if (days >= min) n++;
        }
        return n;
    }

    public JsonObject compare(YearMonth a, YearMonth b) {
        JsonObject ma = month(a), mb = month(b);
        JsonObject o = new JsonObject();
        o.add("a", strip(ma));
        o.add("b", strip(mb));
        JsonObject evo = new JsonObject();
        for (String k : List.of("unique", "connections", "playMs", "avgDailyUnique", "recordConcurrent", "activePlayers", "avgConcurrent")) {
            evo.add(k, pct(mb, ma, k));
        }
        o.add("evolution", evo);
        return o;
    }

    private static JsonObject strip(JsonObject m) {
        JsonObject o = new JsonObject();
        for (String k : List.of("month", "label", "unique", "connections", "playMs", "avgDailyUnique", "avgConcurrent",
                "recordConcurrent", "activePlayers", "activeDays", "inactiveDays", "onlineDays", "noData", "newPlayers", "returns")) {
            if (m.has(k)) o.add(k, m.get(k));
        }
        return o;
    }

    // ================================================================== année

    public JsonObject year(int y) {
        JsonObject o = new JsonObject();
        o.addProperty("year", y);
        Set<String> unique = new HashSet<>();
        long conn = 0, play = 0;
        int record = 0;
        String recordAt = null;
        DayRecord bestDay = null;
        JsonArray months = new JsonArray();
        JsonObject bestM = null, worstM = null;
        for (int m = 1; m <= 12; m++) {
            YearMonth ym = YearMonth.of(y, m);
            JsonObject s = periodSummary(ym.atDay(1), ym.atEndOfMonth());
            JsonObject line = new JsonObject();
            line.addProperty("month", ym.toString());
            line.addProperty("label", Time.monthName(ym));
            if (!s.has("noData")) {
                for (String k : List.of("unique", "connections", "playMs", "avgDailyUnique", "recordConcurrent", "onlineDays")) line.add(k, s.get(k));
                if (bestM == null || s.get("unique").getAsInt() > bestM.get("unique").getAsInt()
                        || (s.get("unique").getAsInt() == bestM.get("unique").getAsInt() && s.get("playMs").getAsLong() > bestM.get("playMs").getAsLong())) bestM = line;
                if (worstM == null || s.get("unique").getAsInt() < worstM.get("unique").getAsInt()
                        || (s.get("unique").getAsInt() == worstM.get("unique").getAsInt() && s.get("playMs").getAsLong() < worstM.get("playMs").getAsLong())) worstM = line;
            } else {
                line.addProperty("noData", true);
            }
            months.add(line);
        }
        for (DayRecord r : records(Year.of(y).atDay(1), Year.of(y).atDay(Year.of(y).length()))) {
            unique.addAll(r.players);
            conn += r.connections;
            play += r.playMs;
            if (r.maxConcurrent > record) { record = r.maxConcurrent; recordAt = r.date; }
            if (bestDay == null || r.players.size() > bestDay.players.size()
                    || (r.players.size() == bestDay.players.size() && r.playMs > bestDay.playMs)) bestDay = r;
        }
        o.add("months", months);
        if (bestM == null) {
            o.addProperty("noData", true);
            return o;
        }
        o.addProperty("unique", unique.size());
        o.addProperty("connections", conn);
        o.addProperty("playMs", play);
        o.add("bestMonth", bestM);
        o.add("worstMonth", worstM);
        o.addProperty("recordConcurrent", record);
        if (recordAt != null) o.addProperty("recordConcurrentDay", recordAt);
        if (bestDay != null) o.add("recordDay", dayLine(LocalDate.parse(bestDay.date), false));
        return o;
    }

    // ================================================================== joueurs

    public JsonObject playerPublic(PlayerRecord p) {
        JsonObject o = new JsonObject();
        o.addProperty("name", p.name);
        VanillaStats v = vanilla.get(p.uuid);
        o.addProperty("hasVanilla", v != null);
        if (v == null) v = EMPTY;
        o.addProperty("playMs", v.playMs());
        JsonObject combat = new JsonObject();
        combat.addProperty("playerKills", v.playerKills);
        combat.addProperty("deaths", v.deaths);
        combat.addProperty("mobKills", v.mobKills);
        combat.addProperty("bossKills", p.bossKills);
        combat.addProperty("damageDealt", v.damageDealt);
        combat.addProperty("damageTaken", v.damageTaken);
        combat.addProperty("victories", v.playerKills + p.bossKills);
        if (v.deaths > 0) combat.addProperty("ratio", r2((double) v.playerKills / v.deaths));
        else if (v.playerKills > 0) combat.addProperty("ratio", v.playerKills);
        o.add("combat", combat);
        JsonObject build = new JsonObject();
        build.addProperty("mined", v.mined);
        build.addProperty("placed", v.placed);
        build.addProperty("crafted", v.crafted);
        build.addProperty("pickedUp", v.pickedUp);
        build.addProperty("used", v.used);
        o.add("construction", build);
        JsonObject expl = new JsonObject();
        expl.addProperty("totalCm", v.totalCm());
        expl.addProperty("walkCm", v.walkCm);
        expl.addProperty("horseCm", v.horseCm);
        expl.addProperty("boatCm", v.boatCm);
        expl.addProperty("flyCm", v.flyCm);
        expl.addProperty("swimCm", v.swimCm);
        expl.addProperty("otherCm", v.otherCm);
        expl.addProperty("jumps", v.jumps);
        expl.addProperty("dimensionsVisited", p.dimensions.size());
        o.add("exploration", expl);
        JsonArray extra = new JsonArray();
        for (var section : CitizenStatsApi.sections(java.util.UUID.fromString(p.uuid))) extra.add(section);
        if (!extra.isEmpty()) o.add("extra", extra);
        return o;
    }

    public JsonObject playerPrivate(PlayerRecord p, boolean withSessions) {
        JsonObject o = playerPublic(p);
        o.addProperty("uuid", p.uuid);
        o.addProperty("online", p.online);
        o.addProperty("firstSeen", p.firstSeen);
        o.addProperty("lastLogin", p.lastLogin);
        o.addProperty("lastLogout", p.lastLogout);
        o.addProperty("lastSeen", p.lastSeen);
        o.addProperty("firstSeenEstimated", p.firstSeenEstimated);
        o.addProperty("lastSeenEstimated", p.lastSeenEstimated);
        o.addProperty("preexisting", p.preexisting);
        String discord = whitelist.discordOf(p.name);
        if (discord != null) {
            o.addProperty("discordId", discord);
            addDiscordName(o, discord);
        }
        o.addProperty("whitelisted", listed(p));
        o.addProperty("source", p.source);
        o.addProperty("connections", p.connections);
        o.addProperty("trackedPlayMs", p.trackedPlayMs);
        if (p.online) o.addProperty("sessionMs", System.currentTimeMillis() - p.sessionStart);
        o.add("activity", activityJson(Activity.of(p, store.server.trackingStart)));
        JsonArray dims = new JsonArray();
        p.dimensions.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).forEach(e -> {
            JsonObject d = new JsonObject();
            d.addProperty("id", e.getKey());
            d.addProperty("ms", e.getValue());
            dims.add(d);
        });
        o.getAsJsonObject("exploration").add("dimensions", dims);
        JsonArray last30 = new JsonArray();
        LocalDate today = Time.today();
        for (int i = 29; i >= 0; i--) {
            LocalDate d = today.minusDays(i);
            JsonObject e = new JsonObject();
            e.addProperty("date", d.toString());
            e.addProperty("ms", p.daily(d.toString()));
            e.addProperty("tracked", !d.isBefore(trackStart()));
            last30.add(e);
        }
        o.add("last30", last30);
        JsonArray months = new JsonArray();
        p.monthly.descendingMap().entrySet().stream().limit(12).forEach(e -> {
            JsonObject m = new JsonObject();
            m.addProperty("month", e.getKey());
            m.addProperty("ms", e.getValue());
            months.add(m);
        });
        o.add("months", months);
        if (withSessions) {
            JsonArray s = new JsonArray();
            for (JsonObject so : store.readSessions(p.uuid, StatsConfig.get().session_history_months, 100)) s.add(so);
            if (p.online) {
                JsonObject cur = new JsonObject();
                cur.addProperty("start", p.sessionStart);
                cur.addProperty("duration", System.currentTimeMillis() - p.sessionStart);
                cur.addProperty("reason", "en cours");
                s.add(cur);
            }
            o.add("sessions", s);
        }
        return o;
    }

    private static JsonObject activityJson(Activity a) {
        JsonObject o = new JsonObject();
        o.addProperty("status", a.status.label);
        o.addProperty("statusCss", a.status.css);
        o.addProperty("activeDays7", a.activeDays7);
        o.addProperty("activeDays30", a.activeDays30);
        o.addProperty("inactiveDays30", a.inactiveDays30);
        o.addProperty("window30", a.window30);
        o.addProperty("play7", a.play7);
        o.addProperty("play30", a.play30);
        o.addProperty("playThisWeek", a.playThisWeek);
        o.addProperty("playThisMonth", a.playThisMonth);
        o.addProperty("daysSinceLast", a.daysSinceLast);
        o.addProperty("msSinceLast", a.msSinceLast);
        o.addProperty("hoursAbsent", a.msSinceLast < 0 ? -1 : a.msSinceLast / 3_600_000L);
        o.addProperty("daysWithoutConnection", a.daysWithoutConnectionSinceTracking);
        o.addProperty("activeDaysTotal", a.activeDaysTotal);
        o.addProperty("avgHoursPerWeek", r2(a.avgHoursPerWeek));
        o.addProperty("avgHoursPerMonth", r2(a.avgHoursPerMonth));
        return o;
    }

    public JsonObject absences() {
        JsonObject o = new JsonObject();
        JsonArray arr = new JsonArray();
        Map<String, Integer> counts = new HashMap<>();
        List<PlayerRecord> list = members();
        list.sort(Comparator.comparing(p -> p.name.toLowerCase()));
        for (PlayerRecord p : list) {
            Activity a = Activity.of(p, store.server.trackingStart);
            JsonObject e = activityJson(a);
            e.addProperty("name", p.name.isEmpty() ? p.uuid.substring(0, 8) : p.name);
            e.addProperty("uuid", p.uuid);
            e.addProperty("online", p.online);
            e.addProperty("lastSeen", p.lastSeen);
            e.addProperty("lastSeenEstimated", p.lastSeenEstimated);
            e.addProperty("source", p.source);
            String d = whitelist.discordOf(p.name);
            if (d != null) {
                e.addProperty("discordId", d);
                addDiscordName(e, d);
                addTicket(e, d);
                if (store.server.justified.containsKey(d)) {
                    markJustified(e, d);
                    counts.merge("Absent justifié", 1, Integer::sum);
                    counts.merge(a.status.label, -1, Integer::sum);
                }
            }
            arr.add(e);
            counts.merge(a.status.label, 1, Integer::sum);
        }
        for (WhitelistSource.Entry w : neverJoined()) {
            JsonObject e = new JsonObject();
            e.addProperty("name", w.pseudo());
            e.addProperty("status", Activity.Status.JAMAIS.label);
            e.addProperty("statusCss", Activity.Status.JAMAIS.css);
            e.addProperty("online", false);
            e.addProperty("lastSeen", 0);
            e.addProperty("msSinceLast", -1);
            e.addProperty("daysSinceLast", -1);
            e.addProperty("activeDays7", 0);
            e.addProperty("activeDays30", 0);
            e.addProperty("inactiveDays30", 0);
            e.addProperty("avgHoursPerWeek", 0);
            e.addProperty("avgHoursPerMonth", 0);
            e.addProperty("source", w.origin());
            if (w.discordId() != null) e.addProperty("discordId", w.discordId());
            arr.add(e);
            counts.merge(Activity.Status.JAMAIS.label, 1, Integer::sum);
        }
        o.add("players", arr);
        o.addProperty("whitelistSource", whitelist.sourceLabel());
        o.addProperty("filtering", whitelist.filtering());
        o.add("leftDiscord", leftDiscordList());
        o.addProperty("discordLoaded", directory.loaded());
        JsonObject c = new JsonObject();
        for (Activity.Status s : Activity.Status.values()) c.addProperty(s.label, counts.getOrDefault(s.label, 0));
        c.addProperty("Absent justifié", counts.getOrDefault("Absent justifié", 0));
        o.add("counts", c);
        return o;
    }

    /** Pseudos de la whitelist qui n'ont encore aucun profil (jamais connectés sur ce serveur). */
    private List<WhitelistSource.Entry> neverJoined() {
        Set<String> known = new HashSet<>();
        for (PlayerRecord p : store.players()) if (!p.name.isEmpty()) known.add(whitelist.norm(p.name));
        List<WhitelistSource.Entry> out = new ArrayList<>();
        if (!whitelist.filtering()) return out;
        for (WhitelistSource.Entry w : whitelist.entries()) {
            if (known.contains(whitelist.norm(w.pseudo()))) continue;
            if (leftDiscord(w.discordId() != null ? w.discordId() : whitelist.discordOf(w.pseudo()))) continue;
            out.add(w);
        }
        return out;
    }

    /** Joueurs whitelistés absents depuis au moins contact_after_days jours, à contacter sur Discord. */
    public JsonObject contacts() {
        StatsConfig cfg = StatsConfig.get();
        int min = cfg.contact_after_days;
        long now = System.currentTimeMillis();
        LocalDate today = Time.today();
        JsonArray arr = new JsonArray();
        int withDiscord = 0, contacted = 0;
        List<JsonObject> rows = new ArrayList<>();
        for (PlayerRecord p : members()) {
            if (p.online) continue;
            Activity a = Activity.of(p, store.server.trackingStart);
            WhitelistSource.Entry w = whitelist.entryOf(p);
            long since;
            boolean never = p.lastSeen <= 0;
            if (!never) since = java.time.temporal.ChronoUnit.DAYS.between(Time.date(p.lastSeen), today);
            else {
                long ref = w != null && w.addedAt() > 0 ? w.addedAt() : p.trackedSince;
                since = ref > 0 ? java.time.temporal.ChronoUnit.DAYS.between(Time.date(ref), today) : -1;
            }
            if (since >= 0 && since < min) continue;
            JsonObject e = new JsonObject();
            e.addProperty("name", p.name.isEmpty() ? p.uuid.substring(0, 8) : p.name);
            e.addProperty("key", whitelist.norm(p.name));
            e.addProperty("uuid", p.uuid);
            e.addProperty("never", never);
            e.addProperty("days", since);
            e.addProperty("lastSeen", p.lastSeen);
            e.addProperty("lastSeenEstimated", p.lastSeenEstimated);
            e.addProperty("status", a.status.label);
            e.addProperty("statusCss", a.status.css);
            VanillaStats v = vanilla.get(p.uuid);
            e.addProperty("playMs", v == null ? 0 : v.playMs());
            e.addProperty("activeDays30", a.activeDays30);
            if (w != null && w.addedAt() > 0) e.addProperty("addedAt", w.addedAt());
            rows.add(e);
        }
        for (WhitelistSource.Entry w : neverJoined()) {
            long since = w.addedAt() > 0 ? java.time.temporal.ChronoUnit.DAYS.between(Time.date(w.addedAt()), today) : -1;
            if (since >= 0 && since < min) continue;
            JsonObject e = new JsonObject();
            e.addProperty("name", w.pseudo());
            e.addProperty("key", whitelist.norm(w.pseudo()));
            e.addProperty("never", true);
            e.addProperty("days", since);
            e.addProperty("lastSeen", 0);
            e.addProperty("status", Activity.Status.JAMAIS.label);
            e.addProperty("statusCss", Activity.Status.JAMAIS.css);
            e.addProperty("playMs", 0);
            e.addProperty("activeDays30", 0);
            if (w.addedAt() > 0) e.addProperty("addedAt", w.addedAt());
            rows.add(e);
        }
        rows.removeIf(e -> {
            String d = whitelist.discordOf(e.get("name").getAsString());
            return d != null && store.server.justified.containsKey(d);
        });
        for (JsonObject e : rows) {
            String name = e.get("name").getAsString();
            String d = whitelist.discordOf(name);
            if (d != null) {
                e.addProperty("discordId", d);
                addDiscordName(e, d);
                addTicket(e, d);
                withDiscord++;
            }
            Long c = store.server.contacted.get(e.get("key").getAsString());
            // Un contact ne compte plus si le joueur est revenu depuis.
            if (c != null && c > e.get("lastSeen").getAsLong()) {
                e.addProperty("contactedAt", c);
                contacted++;
            }
            long days = e.get("days").getAsLong();
            e.addProperty("message", cfg.contact_message.replace("{pseudo}", name).replace("{jours}", days >= 0 ? String.valueOf(days) : "plusieurs"));
        }
        // Un ticket d'absence est déjà ouvert : le joueur n'est plus proposé à contacter, il passe dans « Tickets ouverts ».
        JsonArray withTicket = new JsonArray();
        rows.removeIf(e -> {
            if (!e.has("ticketUrl")) return false;
            withTicket.add(e);
            return true;
        });
        rows.sort(Comparator.<JsonObject>comparingInt(e -> e.has("contactedAt") ? 1 : 0)
                .thenComparing(Comparator.<JsonObject>comparingLong(e -> e.get("days").getAsLong()).reversed()));
        rows.forEach(arr::add);
        JsonObject o = new JsonObject();
        o.add("players", arr);
        o.add("justified", justifiedList());
        o.add("tickets", withTicket);
        o.addProperty("checkDays", cfg.absence_check_days);
        o.addProperty("threshold", min);
        o.addProperty("withDiscord", withDiscord);
        o.addProperty("contacted", contacted);
        o.addProperty("whitelistSource", whitelist.sourceLabel());
        o.addProperty("filtering", whitelist.filtering());
        o.addProperty("now", now);
        return o;
    }

    private String guildCache;

    /** Ajoute le lien du ticket d'absence ouvert pour ce compte Discord, s'il y en a un. */
    private void addTicket(JsonObject o, String discordId) {
        fr.citizen.stats.data.TicketInfo t = store.server.tickets.get(discordId);
        if (t == null) return;
        if (guildCache == null) {
            String[] c = directory.credentials();
            guildCache = c == null ? "" : c[1];
        }
        o.addProperty("ticketAt", t.createdAt);
        if (!guildCache.isEmpty()) o.addProperty("ticketUrl", "https://discord.com/channels/" + guildCache + "/" + t.channelId);
    }

    /** Données pour ouvrir un ticket d'absence. Sous verrou en lecture. */
    public JsonObject absenceInfo(String name, String discordId) {
        JsonObject o = new JsonObject();
        PlayerRecord p = findRecord(name);
        String id = discordId != null && discordId.matches("\\d{15,21}") ? discordId : whitelist.discordOf(name);
        if (id == null && p != null) id = whitelist.discordOf(p.name);
        if (id == null) {
            o.addProperty("error", "Aucun compte Discord lié à " + name + " : impossible d'ouvrir un ticket.");
            return o;
        }
        o.addProperty("discordId", id);
        o.addProperty("pseudo", p != null && !p.name.isEmpty() ? p.name : name);
        if (p != null && p.lastSeen > 0) {
            o.addProperty("days", java.time.temporal.ChronoUnit.DAYS.between(Time.date(p.lastSeen), Time.today()));
            o.addProperty("last", Time.format(p.lastSeen));
        } else {
            o.addProperty("days", -1);
            o.addProperty("last", "jamais connecté");
        }
        return o;
    }

    private void addDiscordName(JsonObject o, String id) {
        DiscordDirectory.Member m = directory.member(id);
        if (m != null) {
            o.addProperty("discordName", m.display());
            if (m.username() != null) o.addProperty("discordUser", m.username());
        }
    }

    // ================================================================== factions et groupes

    private PlayerRecord findRecord(String name) {
        if (name == null || name.isBlank()) return null;
        String n = whitelist.norm(name);
        PlayerRecord best = null;
        for (PlayerRecord p : store.players()) {
            if (p.name.isEmpty() || !whitelist.norm(p.name).equals(n)) continue;
            if (best == null || p.lastSeen > best.lastSeen) best = p;
        }
        return best;
    }

    /** Ligne de suivi d'un membre : statut, absence, activité, Discord. */
    private JsonObject memberRow(PlayerRecord p, String fallbackName, String discordId) {
        int min = StatsConfig.get().contact_after_days;
        JsonObject e = new JsonObject();
        e.addProperty("name", p != null && !p.name.isEmpty() ? p.name : fallbackName);
        if (discordId == null && p != null) discordId = whitelist.discordOf(p.name);
        if (discordId != null && !discordId.isEmpty()) {
            e.addProperty("discordId", discordId);
            addDiscordName(e, discordId);
            addTicket(e, discordId);
        }
        if (p == null) {
            e.addProperty("status", Activity.Status.JAMAIS.label);
            e.addProperty("statusCss", Activity.Status.JAMAIS.css);
            e.addProperty("days", -1);
            e.addProperty("inactive", true);
            e.addProperty("lastSeen", 0);
            return e;
        }
        Activity a = Activity.of(p, store.server.trackingStart);
        e.addProperty("uuid", p.uuid);
        e.addProperty("online", p.online);
        e.addProperty("status", a.status.label);
        e.addProperty("statusCss", a.status.css);
        e.addProperty("days", a.daysSinceLast);
        e.addProperty("msSinceLast", a.msSinceLast);
        e.addProperty("lastSeen", p.lastSeen);
        e.addProperty("lastSeenEstimated", p.lastSeenEstimated);
        e.addProperty("activeDays7", a.activeDays7);
        e.addProperty("activeDays30", a.activeDays30);
        e.addProperty("play7", a.play7);
        e.addProperty("play30", a.play30);
        e.addProperty("avgHoursPerWeek", r2(a.avgHoursPerWeek));
        e.addProperty("connections", p.connections);
        VanillaStats v = vanilla.get(p.uuid);
        e.addProperty("playMs", v == null ? 0 : v.playMs());
        e.addProperty("inactive", !p.online && (a.daysSinceLast < 0 || a.daysSinceLast >= min));
        markJustified(e, discordId);
        return e;
    }

    /** Joueur en absence justifiée : statut dédié, n'est plus compté comme inactif. */
    private void markJustified(JsonObject e, String discordId) {
        if (discordId == null) return;
        fr.citizen.stats.data.JustifiedAbsence j = store.server.justified.get(discordId);
        if (j == null) return;
        e.addProperty("justified", true);
        e.addProperty("status", "Absent justifié");
        e.addProperty("statusCss", "justifie");
        e.addProperty("inactive", false);
        e.addProperty("justifiedSince", j.since);
        if (!j.returnDate.isEmpty()) e.addProperty("returnDate", j.returnDate);
        e.addProperty("needsCheck", needsCheck(j));
    }

    private boolean needsCheck(fr.citizen.stats.data.JustifiedAbsence j) {
        long days = StatsConfig.get().absence_check_days;
        if (System.currentTimeMillis() - Math.max(j.lastCheck, j.since) >= days * 86_400_000L) return true;
        if (!j.returnDate.isEmpty()) {
            try {
                return LocalDate.parse(j.returnDate).isBefore(Time.today());
            } catch (Exception ignored) { }
        }
        return false;
    }

    /** Liste des absences justifiées pour le staff. */
    private JsonArray justifiedList() {
        JsonArray arr = new JsonArray();
        List<fr.citizen.stats.data.JustifiedAbsence> list = new ArrayList<>(store.server.justified.values());
        list.sort(Comparator.comparingLong(j -> j.since));
        for (fr.citizen.stats.data.JustifiedAbsence j : list) {
            JsonObject e = new JsonObject();
            PlayerRecord p = null;
            for (String n : whitelist.namesOf(j.discordId)) {
                PlayerRecord c = findRecord(n);
                if (c != null && (p == null || c.lastSeen > p.lastSeen)) p = c;
            }
            if (p == null) p = findRecord(j.name);
            if (p != null && !listed(p)) continue;
            if (leftDiscord(j.discordId)) continue;
            e.addProperty("name", p != null ? p.name : j.name);
            if (p != null) {
                e.addProperty("uuid", p.uuid);
                e.addProperty("lastSeen", p.lastSeen);
            }
            e.addProperty("discordId", j.discordId);
            addDiscordName(e, j.discordId);
            e.addProperty("since", j.since);
            e.addProperty("days", java.time.temporal.ChronoUnit.DAYS.between(Time.date(j.since), Time.today()));
            if (!j.returnDate.isEmpty()) e.addProperty("returnDate", j.returnDate);
            if (!j.reason.isEmpty()) e.addProperty("reason", j.reason);
            e.addProperty("lastCheck", j.lastCheck);
            e.addProperty("source", j.source);
            e.addProperty("needsCheck", needsCheck(j));
            arr.add(e);
        }
        return arr;
    }

    private JsonObject groupJson(String name, String kind, List<JsonObject> rows) {
        rows.sort(Comparator.<JsonObject>comparingInt(e -> e.has("online") && e.get("online").getAsBoolean() ? 0 : 1)
                .thenComparing(Comparator.<JsonObject>comparingLong(e -> {
                    long d = e.get("days").getAsLong();
                    return d < 0 ? Long.MAX_VALUE : d;
                }).reversed()));
        JsonObject g = new JsonObject();
        g.addProperty("name", name);
        g.addProperty("kind", kind);
        int inactive = 0, active = 0, online = 0;
        JsonArray arr = new JsonArray();
        for (JsonObject r : rows) {
            if (r.get("inactive").getAsBoolean()) inactive++;
            if ("actif".equals(r.get("statusCss").getAsString())) active++;
            if (r.has("online") && r.get("online").getAsBoolean()) online++;
            arr.add(r);
        }
        g.addProperty("count", rows.size());
        g.addProperty("inactive", inactive);
        g.addProperty("active", active);
        g.addProperty("online", online);
        g.add("members", arr);
        return g;
    }

    public JsonObject factions() {
        JsonObject o = new JsonObject();
        JsonArray groups = new JsonArray();
        for (FactionSource.Faction f : factionSource.factions()) {
            List<JsonObject> rows = new ArrayList<>();
            for (FactionSource.Member m : f.members()) {
                PlayerRecord p = store.player(m.uuid());
                if (p != null && !listed(p)) continue;
                if (p == null && whitelist.filtering() && whitelist.discordOf(m.name()) == null && findRecord(m.name()) == null) continue;
                JsonObject r = memberRow(p, m.name(), null);
                r.addProperty("grade", m.gradeName());
                r.addProperty("gradeRank", m.gradeRank());
                if (m.joinedAt() > 0) r.addProperty("joinedAt", m.joinedAt());
                rows.add(r);
            }
            groups.add(groupJson(f.name(), "faction", rows));
        }
        for (String name : StatsConfig.get().manual_groups) {
            List<JsonObject> rows = new ArrayList<>();
            for (GroupMember gm : store.server.groups.getOrDefault(name, List.of())) {
                PlayerRecord p = null;
                List<String> names = new ArrayList<>(whitelist.namesOf(gm.discordId));
                if (!gm.minecraft.isEmpty()) names.add(0, gm.minecraft);
                for (String n : names) {
                    PlayerRecord c = findRecord(n);
                    if (c != null && (p == null || c.online || (!p.online && c.lastSeen > p.lastSeen))) p = c;
                }
                if (p != null && !listed(p)) continue;
                if (p == null && leftDiscord(gm.discordId)) continue;
                String label = !names.isEmpty() ? names.get(0) : gm.label;
                JsonObject r = memberRow(p, label, gm.discordId.isEmpty() ? null : gm.discordId);
                r.addProperty("key", gm.discordId.isEmpty() ? "mc:" + gm.minecraft : gm.discordId);
                r.addProperty("addedAt", gm.addedAt);
                if (names.size() > 1) r.addProperty("accounts", String.join(" / ", names));
                if (names.isEmpty()) r.addProperty("noMinecraft", true);
                rows.add(r);
            }
            groups.add(groupJson(name, "manuel", rows));
        }
        o.add("groups", groups);
        o.addProperty("threshold", StatsConfig.get().contact_after_days);
        o.addProperty("discordMembers", directory.size());
        o.addProperty("discordError", directory.lastError());
        o.addProperty("discordPartial", directory.partial());
        return o;
    }

    /** Sous verrou en écriture. */
    /** Hors verrou : recherche du pseudo Discord directement auprès de Discord quand la liste complète n'est pas disponible. */
    public String searchDiscord(String value) {
        if (directory.findId(value) != null || !directory.partial()) return null;
        return directory.searchId(value);
    }

    public JsonObject addToGroup(String group, String value, String searchedId) {
        List<GroupMember> list = store.server.groups.computeIfAbsent(group, k -> new ArrayList<>());
        GroupMember gm = new GroupMember();
        gm.label = value;
        gm.addedAt = System.currentTimeMillis();
        String id = directory.findId(value);
        if (id == null && searchedId != null && findRecord(value) == null && whitelist.discordOf(value) == null) id = searchedId;
        String msg;
        if (id != null) {
            gm.discordId = id;
            List<String> names = whitelist.namesOf(id);
            DiscordDirectory.Member m = directory.member(id);
            String who = m != null ? m.display() : value;
            msg = names.isEmpty() ? who + " ajouté, mais aucun pseudo Minecraft n'est lié à ce compte Discord (whitelist ou /pseudo)."
                    : who + " ajouté (" + String.join(" / ", names) + ").";
        } else {
            PlayerRecord p = findRecord(value);
            String d = whitelist.discordOf(value);
            if (p == null && d == null) {
                JsonObject err = new JsonObject();
                err.addProperty("error", "« " + value + " » introuvable : ce n'est ni un membre du Discord, ni un joueur connu du serveur."
                        + (directory.size() == 0 ? " (La liste des membres Discord n'est pas encore chargée.)" : ""));
                return err;
            }
            if (d != null) gm.discordId = d;
            gm.minecraft = p != null ? p.name : value;
            msg = gm.minecraft + " ajouté.";
        }
        for (GroupMember x : list) {
            boolean same = (!gm.discordId.isEmpty() && gm.discordId.equals(x.discordId))
                    || (!gm.minecraft.isEmpty() && whitelist.norm(gm.minecraft).equals(whitelist.norm(x.minecraft)));
            if (same) {
                JsonObject err = new JsonObject();
                err.addProperty("error", "Ce joueur est déjà dans " + group + ".");
                return err;
            }
        }
        list.add(gm);
        JsonObject ok = new JsonObject();
        ok.addProperty("message", msg);
        return ok;
    }

    /** Sous verrou en écriture. */
    public JsonObject removeFromGroup(String group, String key) {
        List<GroupMember> list = store.server.groups.getOrDefault(group, new ArrayList<>());
        boolean removed = list.removeIf(x -> key.equals(x.discordId) || (key.startsWith("mc:") && x.discordId.isEmpty()
                && whitelist.norm(key.substring(3)).equals(whitelist.norm(x.minecraft))));
        JsonObject o = new JsonObject();
        if (!removed) o.addProperty("error", "Membre introuvable dans " + group + ".");
        else o.addProperty("message", "Retiré de " + group + ".");
        return o;
    }

    public JsonArray playerNames() {
        JsonArray arr = new JsonArray();
        members().stream().map(p -> p.name).filter(n -> !n.isEmpty()).sorted(String.CASE_INSENSITIVE_ORDER).forEach(arr::add);
        return arr;
    }
}
