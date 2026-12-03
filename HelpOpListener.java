package dev.serverhelp.helpop;

import dev.serverhelp.ServerHelpPlugin;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public final class HelpOpListener implements Listener {

    private final ServerHelpPlugin plugin;

    public HelpOpListener(ServerHelpPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Si el jugador esta en un chat privado de ticket, su mensaje solo lo ven los dos participantes.
     * Prioridad LOWEST: se cancela antes de que otros plugins de chat lo reenvien a todos.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        if (plugin.helpop().handleChat(event.getPlayer(), text)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.helpop().onJoin(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.helpop().onQuit(event.getPlayer());
    }
}
