package dev.serverhelp;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

/**
 * /reglas: pregunta si quiere abrir el enlace de las reglas (botones SI / NO).
 * Si "rules-confirmation" es false en el config, envia el enlace directamente.
 */
public final class RulesCommand implements CommandExecutor {

    private static final String DEFAULT_URL = "https://conchalismp.github.io/conchalismp/";

    private final ServerHelpPlugin plugin;

    public RulesCommand(ServerHelpPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // El boton [NO] ejecuta "/reglas no"
        if (args.length >= 1 && args[0].equalsIgnoreCase("no")) {
            sender.sendMessage(plugin.messages().get("rules-declined"));
            return true;
        }

        String url = plugin.getConfig().getString("rules-url", DEFAULT_URL);
        boolean ask = plugin.getConfig().getBoolean("rules-confirmation", true);
        sender.sendMessage(plugin.messages().get(ask ? "rules-ask" : "rules-link",
                Placeholder.parsed("url", url)));
        return true;
    }
}
