package fr.citizen.stats;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Intégrations facultatives avec les autres mods Citizen : aucune n'est obligatoire. */
public final class Integrations {
    private Integrations() { }

    private static final String[] CITIZEN_MODS = {
            "citizenadmin", "citizeneconomy", "citizenguilds", "citizenfactions",
            "citizenmetiers", "citizenquetes", "citizenbedrock", "citizenhub"
    };
    private static Method adminCheck;
    private static boolean adminLookedUp;

    public static void detect() {
        List<String> found = new ArrayList<>();
        for (String id : CITIZEN_MODS) if (ModList.get().isLoaded(id)) found.add(id);
        CitizenStats.LOGGER.info("Citizen Stats : mods Citizen détectés : {}", found.isEmpty() ? "aucun" : String.join(", ", found));
    }

    /** Admin Citizen Admin (si installé). */
    private static boolean isCitizenAdmin(ServerPlayer p) {
        if (!adminLookedUp) {
            adminLookedUp = true;
            if (ModList.get().isLoaded("citizenadmin")) {
                try {
                    adminCheck = Class.forName("fr.citizen.admin.AdminService").getMethod("isCitizenAdmin", ServerPlayer.class);
                } catch (Throwable t) {
                    CitizenStats.LOGGER.warn("Citizen Stats : Citizen Admin présent mais non reconnu, seule la permission vanilla sera utilisée");
                }
            }
        }
        if (adminCheck == null) return false;
        try {
            return (boolean) adminCheck.invoke(null, p);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isStaff(CommandSourceStack src) {
        if (src.hasPermission(StatsConfig.get().staff_permission_level)) return true;
        return src.getEntity() instanceof ServerPlayer p && isCitizenAdmin(p);
    }
}
