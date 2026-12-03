package dev.serverhelp.admin;

import dev.serverhelp.ServerHelpPlugin;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;

public final class AdminCommand implements CommandExecutor, TabCompleter {

    private final ServerHelpPlugin plugin;

    public AdminCommand(ServerHelpPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        AdminManager admin = plugin.admin();

        if (args.length >= 1 && args[0].equalsIgnoreCase("reload")) {
            boolean allowed = !(sender instanceof Player p) || plugin.isAdminWhitelisted(p) || admin.isActive(p);
            if (!allowed) {
                sender.sendMessage(plugin.messages().get("no-permission"));
                return true;
            }
            plugin.reloadAll();
            sender.sendMessage(plugin.messages().get("reloaded"));
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().get("players-only"));
            return true;
        }

        // Quien ya esta en modo admin siempre puede salir, aunque lo hayan quitado de la lista.
        if (admin.isActive(player)) {
            if (admin.exit(player)) {
                player.sendMessage(plugin.messages().get("admin-exited"));
            } else {
                player.sendMessage(plugin.messages().get("admin-restore-failed"));
            }
            return true;
        }

        if (!plugin.isAdminWhitelisted(player)) {
            player.sendMessage(plugin.messages().get("no-permission"));
            return true;
        }

        if (admin.enter(player)) {
            player.sendMessage(plugin.messages().get("admin-entered"));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1 && (!(sender instanceof Player p) || plugin.isAdminWhitelisted(p) || plugin.admin().isActive(p))) {
            return "reload".startsWith(args[0].toLowerCase()) ? List.of("reload") : List.of();
        }
        return List.of();
    }
}
