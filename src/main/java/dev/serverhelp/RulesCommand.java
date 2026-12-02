package dev.serverhelp;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

/** /reglas: envia al jugador un enlace clicable a la web de reglas (configurable en config.yml). */
public final class RulesCommand implements CommandExecutor {

    private static final String DEFAULT_URL = "https://conchalismp.github.io/conchalismp/";

    private final ServerHelpPlugin plugin;

    public RulesCommand(ServerHelpPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String url = plugin.getConfig().getString("rules-url", DEFAULT_URL);
        sender.sendMessage(plugin.messages().get("rules-link", Placeholder.parsed("url", url)));
        return true;
    }
}
