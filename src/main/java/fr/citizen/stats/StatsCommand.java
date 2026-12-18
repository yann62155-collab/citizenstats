package fr.citizen.stats;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import fr.citizen.stats.data.PlayerRecord;
import fr.citizen.stats.data.StatsStore;
import fr.citizen.stats.report.Activity;
import fr.citizen.stats.track.Tracker;
import fr.citizen.stats.track.VanillaStats;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Commandes /stats : elles renvoient vers les pages du site des statistiques. */
public final class StatsCommand {
    private StatsCommand() { }

    public static void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("stats")
                .executes(StatsCommand::me)
                .then(Commands.literal("joueur")
                        .then(Commands.argument("pseudo", StringArgumentType.word())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(names(), b))
                                .executes(StatsCommand::player)))
                .then(Commands.literal("serveur").executes(c -> link(c, "Statistiques globales de Citizen", "/#/serveur")))
                .then(Commands.literal("classement").executes(c -> link(c, "Classements", "/#/classements")))
                .then(Commands.literal("mois").executes(c -> link(c, "Rapport mensuel", "/#/mois")))
                .then(Commands.literal("semaine").executes(c -> link(c, "Rapport hebdomadaire", "/#/semaine")))
                .then(Commands.literal("année").executes(c -> link(c, "Statistiques annuelles", "/#/annee")))
                .then(Commands.literal("annee").executes(c -> link(c, "Statistiques annuelles", "/#/annee")))
                .then(Commands.literal("calendrier").executes(c -> link(c, "Calendrier de fréquentation", "/#/calendrier")))
                .then(Commands.literal("heures").executes(c -> link(c, "Heures de pointe", "/#/heures")))
                .then(Commands.literal("nouveaulien").executes(StatsCommand::newLink))
                .then(Commands.literal("admin").requires(Integrations::isStaff).executes(StatsCommand::admin))
                .then(Commands.literal("reload").requires(Integrations::isStaff).executes(StatsCommand::reload));
        d.register(root);
    }

    private static List<String> names() {
        Tracker t = CitizenStats.tracker();
        List<String> out = new ArrayList<>();
        if (t == null) return out;
        t.store().lock.readLock().lock();
        try {
            for (PlayerRecord p : t.store().players()) if (!p.name.isEmpty()) out.add(p.name);
        } finally {
            t.store().lock.readLock().unlock();
        }
        return out;
    }

    private static MutableComponent url(String url) {
        return Component.literal(url).withStyle(s -> s.withColor(ChatFormatting.GOLD).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Ouvrir dans le navigateur"))));
    }

    private static MutableComponent title(String t) {
        return Component.literal("⚜ " + t + " ⚜").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
    }

    private static String base() { return StatsConfig.get().public_url; }

    private static int link(CommandContext<CommandSourceStack> c, String label, String path) {
        c.getSource().sendSuccess(() -> title(label).append(Component.literal("\n")).append(url(base() + path)), false);
        return 1;
    }

    private static int me(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        ServerPlayer sp = src.getPlayer();
        Tracker t = CitizenStats.tracker();
        if (sp == null || t == null) {
            src.sendSuccess(() -> title("Citizen Stats").append(Component.literal("\n")).append(url(base())), false);
            return 1;
        }
        StatsStore store = t.store();
        String token;
        Activity a;
        store.lock.readLock().lock();
        try {
            PlayerRecord p = store.player(sp.getStringUUID());
            if (p == null) {
                src.sendFailure(Component.literal("Tes statistiques sont en cours d'enregistrement, réessaie dans un instant."));
                return 0;
            }
            token = p.token;
            a = Activity.of(p, store.server.trackingStart);
        } finally {
            store.lock.readLock().unlock();
        }
        VanillaStats v = t.vanilla().get(sp.getStringUUID());
        String play = v == null ? "—" : Time.duration(v.playMs());
        MutableComponent msg = title("Mes statistiques")
                .append(Component.literal("\nTemps de jeu total : ").withStyle(ChatFormatting.GRAY)).append(Component.literal(play).withStyle(ChatFormatting.WHITE))
                .append(Component.literal("\n7 derniers jours : ").withStyle(ChatFormatting.GRAY)).append(Component.literal(Time.duration(a.play7) + " (" + a.activeDays7 + " j actifs)").withStyle(ChatFormatting.WHITE))
                .append(Component.literal("\nStatut : ").withStyle(ChatFormatting.GRAY)).append(Component.literal(a.status.label).withStyle(ChatFormatting.WHITE))
                .append(Component.literal("\nTon registre personnel (lien privé, ne le partage pas) :\n").withStyle(ChatFormatting.GRAY))
                .append(url(base() + "/moi?t=" + token));
        src.sendSuccess(() -> msg, false);
        return 1;
    }

    private static int player(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "pseudo");
        Tracker t = CitizenStats.tracker();
        if (t == null) return 0;
        PlayerRecord p;
        int bosses;
        String realName, uuid;
        t.store().lock.readLock().lock();
        try {
            p = t.store().playerByName(name);
            if (p == null) {
                c.getSource().sendFailure(Component.literal("Aucun joueur enregistré sous le nom « " + name + " »."));
                return 0;
            }
            bosses = p.bossKills;
            realName = p.name;
            uuid = p.uuid;
        } finally {
            t.store().lock.readLock().unlock();
        }
        VanillaStats v = t.vanilla().get(uuid);
        MutableComponent msg = title("Registre de " + realName);
        if (v == null) {
            msg.append(Component.literal("\nAucune statistique Minecraft disponible pour l'instant.").withStyle(ChatFormatting.GRAY));
        } else {
            msg.append(line("Temps de jeu", Time.duration(v.playMs())))
                    .append(line("Joueurs vaincus / morts", v.playerKills + " / " + v.deaths))
                    .append(line("Monstres tués", String.valueOf(v.mobKills)))
                    .append(line("Boss vaincus", String.valueOf(bosses)))
                    .append(line("Blocs minés / posés", v.mined + " / " + v.placed))
                    .append(line("Distance parcourue", String.format(Time.FR, "%.1f km", v.totalCm() / 100000.0)));
        }
        msg.append(Component.literal("\n")).append(url(base() + "/#/joueur/" + URLEncoder.encode(realName, StandardCharsets.UTF_8)));
        c.getSource().sendSuccess(() -> msg, false);
        return 1;
    }

    private static MutableComponent line(String label, String value) {
        return Component.literal("\n" + label + " : ").withStyle(ChatFormatting.GRAY).append(Component.literal(value).withStyle(ChatFormatting.WHITE));
    }

    private static int newLink(CommandContext<CommandSourceStack> c) {
        ServerPlayer sp = c.getSource().getPlayer();
        Tracker t = CitizenStats.tracker();
        if (sp == null || t == null) return 0;
        String token;
        t.store().lock.writeLock().lock();
        try {
            PlayerRecord p = t.store().player(sp.getStringUUID());
            if (p == null) return 0;
            p.token = StatsStore.newToken();
            token = p.token;
        } finally {
            t.store().lock.writeLock().unlock();
        }
        t.store().saveAsync();
        c.getSource().sendSuccess(() -> title("Nouveau lien personnel")
                .append(Component.literal("\nL'ancien lien ne fonctionne plus.\n").withStyle(ChatFormatting.GRAY))
                .append(url(base() + "/moi?t=" + token)), false);
        return 1;
    }

    private static int admin(CommandContext<CommandSourceStack> c) {
        if (CitizenStats.web() == null) return 0;
        String link = CitizenStats.web().createStaffLink();
        c.getSource().sendSuccess(() -> title("Espace statistiques du staff")
                .append(Component.literal("\nLien à usage unique, valable 10 minutes :\n").withStyle(ChatFormatting.GRAY))
                .append(url(link)), false);
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> c) {
        StatsConfig.load();
        c.getSource().sendSuccess(() -> Component.literal("Configuration de Citizen Stats rechargée. (Le port du site ne change qu'au redémarrage.)").withStyle(ChatFormatting.GREEN), true);
        return 1;
    }
}
