package dev.serverhelp.admin;

import dev.serverhelp.ServerHelpPlugin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public final class AdminListener implements Listener {

    private final ServerHelpPlugin plugin;

    public AdminListener(ServerHelpPlugin plugin) {
        this.plugin = plugin;
    }

    private AdminManager admin() {
        return plugin.admin();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        admin().restoreIfPending(event.getPlayer());
    }

    /** Si un admin se desconecta en modo admin, recupera sus cosas y pierde el op antes de guardarse sus datos. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        if (admin().isActive(p)) {
            admin().exit(p);
        }
    }

    /** En modo admin no se sueltan ni objetos ni XP al morir (son del "inventario de admin"). */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent event) {
        if (admin().isActive(event.getEntity())) {
            event.setKeepInventory(true);
            event.getDrops().clear();
            event.setKeepLevel(true);
            event.setDroppedExp(0);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        Player p = event.getPlayer();
        if (admin().isActive(p) && plugin.getConfig().getBoolean("admin-mode.block-item-drop", true)) {
            event.setCancelled(true);
            p.sendMessage(plugin.messages().get("admin-drop-blocked"));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player p
                && admin().isActive(p)
                && plugin.getConfig().getBoolean("admin-mode.block-item-pickup", true)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player p
                && blocksContainer(p, event.getView().getTopInventory().getType())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player p
                && blocksContainer(p, event.getView().getTopInventory().getType())) {
            event.setCancelled(true);
        }
    }

    private boolean blocksContainer(Player p, InventoryType topType) {
        return admin().isActive(p)
                && plugin.getConfig().getBoolean("admin-mode.block-container-interaction", false)
                && topType != InventoryType.CRAFTING
                && topType != InventoryType.CREATIVE;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player p = event.getPlayer();
        if (admin().isActive(p) && plugin.getConfig().getBoolean("admin-mode.log-commands", true)) {
            admin().logCommand(p, event.getMessage());
        }
    }
}
