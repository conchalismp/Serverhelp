package dev.serverhelp.helpop;

import dev.serverhelp.ServerHelpPlugin;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class HelpOpCommand implements CommandExecutor, TabCompleter {

    private static final List<String> STAFF_SUBCOMMANDS = List.of("list", "accept", "close");

    private final ServerHelpPlugin plugin;

    public HelpOpCommand(ServerHelpPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(plugin.messages().get("players-only"));
            return true;
        }
        HelpOpManager helpop = plugin.helpop();
        boolean staff = plugin.isStaff(p);

        if (args.length == 0) {
            p.sendMessage(plugin.messages().get(staff ? "usage-staff" : "usage-player"));
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);

        if (staff) {
            switch (sub) {
                case "list" -> helpop.list(p);
                case "accept" -> {
                    Integer id = parseId(p, args);
                    if (id != null || args.length < 2) helpop.accept(p, id);
                }
                case "close" -> {
                    Integer id = parseId(p, args);
                    if (id != null || args.length < 2) helpop.staffClose(p, id);
                }
                default -> p.sendMessage(plugin.messages().get("usage-staff"));
            }
            return true;
        }

        // Jugador normal: "/helpop close" cierra su ticket; cualquier otra cosa es el mensaje del ticket.
        if (args.length == 1 && (sub.equals("close") || sub.equals("cancel"))) {
            helpop.playerClose(p);
            return true;
        }
        helpop.create(p, String.join(" ", args));
        return true;
    }

    /** Devuelve el id indicado en args[1], o null si no hay (o si no es un numero; en ese caso avisa al jugador). */
    private Integer parseId(Player p, String[] args) {
        if (args.length < 2) return null;
        try {
            return Integer.parseInt(args[1].replace("#", ""));
        } catch (NumberFormatException e) {
            p.sendMessage(plugin.messages().get("invalid-id"));
            return null;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player p)) return List.of();

        if (!plugin.isStaff(p)) {
            return args.length == 1 && "close".startsWith(args[0].toLowerCase(Locale.ROOT)) ? List.of("close") : List.of();
        }

        if (args.length == 1) {
            List<String> out = new ArrayList<>();
            for (String s : STAFF_SUBCOMMANDS) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
            }
            return out;
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("accept") || args[0].equalsIgnoreCase("close"))) {
            List<String> out = new ArrayList<>();
            for (String id : plugin.helpop().openTicketIds()) {
                if (id.startsWith(args[1])) out.add(id);
            }
            return out;
        }
        return List.of();
    }
}
