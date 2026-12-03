package dev.serverhelp.admin;

import dev.serverhelp.AdminLogCategory;
import dev.serverhelp.ServerHelpPlugin;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Restricciones del modo admin + registro de todo lo que hace el admin (ver AdminLogCategory). */
public final class AdminListener implements Listener {

    private static final List<String> DEFAULT_CONTAINERS = List.of(
            "CHEST", "BARREL", "SHULKER_BOX", "ENDER_CHEST", "HOPPER", "DISPENSER", "DROPPER",
            "FURNACE", "SMOKER", "BREWING_STAND");
    private static final List<String> DEFAULT_SENSITIVE = List.of(
            "SPAWNER", "BEDROCK", "COMMAND_BLOCK", "STRUCTURE_BLOCK", "BARRIER", "TNT", "END_PORTAL_FRAME");

    private static final Set<InventoryType> CONTAINER_TYPES = EnumSet.of(
            InventoryType.CHEST, InventoryType.BARREL, InventoryType.SHULKER_BOX, InventoryType.ENDER_CHEST,
            InventoryType.HOPPER, InventoryType.DISPENSER, InventoryType.DROPPER, InventoryType.FURNACE,
            InventoryType.BLAST_FURNACE, InventoryType.SMOKER, InventoryType.BREWING);

    private final ServerHelpPlugin plugin;
    private Set<String> containerBlocks = Set.of();
    private Set<String> sensitiveBlocks = Set.of();

    public AdminListener(ServerHelpPlugin plugin) {
        this.plugin = plugin;
        reloadSettings();
    }

    public void reloadSettings() {
        containerBlocks = readList("admin-logs.container-blocks", DEFAULT_CONTAINERS);
        sensitiveBlocks = readList("admin-logs.sensitive-blocks", DEFAULT_SENSITIVE);
    }

    private Set<String> readList(String path, List<String> defaults) {
        List<String> raw = plugin.getConfig().contains(path) ? plugin.getConfig().getStringList(path) : defaults;
        Set<String> out = new HashSet<>();
        for (String s : raw) out.add(s.trim().toUpperCase(Locale.ROOT));
        return out;
    }

    private AdminManager admin() {
        return plugin.admin();
    }

    /** Admin en modo admin y que no esta siendo restaurado por el propio plugin. */
    private boolean tracked(Player p) {
        return admin().isActive(p) && !admin().isRestoring(p);
    }

    private void log(Player p, AdminLogCategory category, String text) {
        plugin.logs().admin(p.getName(), category, text);
    }

    // ------------------------------------------------------------------ sesion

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

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameMode(PlayerGameModeChangeEvent event) {
        Player p = event.getPlayer();
        if (tracked(p)) {
            log(p, AdminLogCategory.SESIONES, "CAMBIO de gamemode a " + event.getNewGameMode().name().toLowerCase(Locale.ROOT));
        }
    }

    // ------------------------------------------------------------------ restricciones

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

    // ------------------------------------------------------------------ registro: comandos / chat

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player p = event.getPlayer();
        if (!tracked(p)) return;
        String message = event.getMessage();
        log(p, AdminLogCategory.COMANDOS, message);

        if (message.length() > 1) {
            String first = message.substring(1).split(" ", 2)[0].toLowerCase(Locale.ROOT);
            if (first.startsWith("minecraft:")) first = first.substring("minecraft:".length());
            if (first.equals("give") || first.equals("item")) {
                log(p, AdminLogCategory.ITEMS, "COMANDO " + message);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player p = event.getPlayer();
        if (tracked(p)) {
            log(p, AdminLogCategory.CHAT, PlainTextComponentSerializer.plainText().serialize(event.message()));
        }
    }

    // ------------------------------------------------------------------ registro: items

    /** Items que el admin saca del inventario creativo. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCreative(InventoryCreativeEvent event) {
        if (!(event.getWhoClicked() instanceof Player p) || !tracked(p)) return;
        ItemStack cursor = event.getCursor();
        if (cursor == null || cursor.getType().isAir()) return;
        log(p, AdminLogCategory.ITEMS, "CREATIVO " + describe(cursor));
    }

    // ------------------------------------------------------------------ registro: contenedores

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player p) || !tracked(p)) return;
        Inventory inv = event.getInventory();
        if (!CONTAINER_TYPES.contains(inv.getType())) return;
        log(p, AdminLogCategory.CONTENEDORES, "ABRIO " + inv.getType().name().toLowerCase(Locale.ROOT) + " en " + where(inv.getLocation()));
    }

    /** Items que el admin mete o saca de un contenedor. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onClickLog(InventoryClickEvent event) {
        if (event instanceof InventoryCreativeEvent) return;
        if (!(event.getWhoClicked() instanceof Player p) || !tracked(p)) return;
        if (!plugin.logs().isEnabled(AdminLogCategory.CONTENEDORES)) return;

        Inventory top = event.getView().getTopInventory();
        if (!CONTAINER_TYPES.contains(top.getType())) return;
        Inventory clicked = event.getClickedInventory();
        if (clicked == null) return;
        boolean inTop = clicked.equals(top);

        ItemStack item;
        String verb;
        switch (event.getAction()) {
            case MOVE_TO_OTHER_INVENTORY -> {
                item = event.getCurrentItem();
                verb = inTop ? "SACO de" : "METIO en";
            }
            case PLACE_ALL, PLACE_ONE, PLACE_SOME -> {
                if (!inTop) return;
                item = event.getCursor();
                verb = "METIO en";
            }
            case PICKUP_ALL, PICKUP_HALF, PICKUP_ONE, PICKUP_SOME -> {
                if (!inTop) return;
                item = event.getCurrentItem();
                verb = "SACO de";
            }
            case SWAP_WITH_CURSOR -> {
                if (!inTop) return;
                item = event.getCursor();
                verb = "CAMBIO en";
            }
            default -> {
                return;
            }
        }
        if (item == null || item.getType().isAir()) return;
        log(p, AdminLogCategory.CONTENEDORES,
                verb + " " + top.getType().name().toLowerCase(Locale.ROOT) + " en " + where(top.getLocation())
                        + ": " + describe(item));
    }

    // ------------------------------------------------------------------ registro: bloques

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        blockAction(event.getPlayer(), "COLOCO", event.getBlockPlaced().getType(), event.getBlockPlaced().getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        blockAction(event.getPlayer(), "ROMPIO", event.getBlock().getType(), event.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent event) {
        Player p = event.getPlayer();
        if (tracked(p) && event.getBucket() == Material.LAVA_BUCKET) {
            log(p, AdminLogCategory.SENSIBLES, "VACIO lava_bucket en " + where(event.getBlock().getLocation()));
        }
    }

    private void blockAction(Player p, String verb, Material material, Location location) {
        if (!tracked(p)) return;
        AdminLogCategory category = classify(material);
        if (!plugin.logs().isEnabled(category)) return;
        log(p, category, verb + " " + material.name().toLowerCase(Locale.ROOT) + " en " + where(location));
    }

    private AdminLogCategory classify(Material material) {
        String name = material.name();
        if (matches(sensitiveBlocks, name)) return AdminLogCategory.SENSIBLES;
        if (matches(containerBlocks, name)) return AdminLogCategory.CONTENEDORES;
        return AdminLogCategory.OTROS_BLOQUES;
    }

    /** "CHEST" coincide con CHEST y TRAPPED_CHEST; "SHULKER_BOX" con todos los colores. */
    private static boolean matches(Set<String> entries, String name) {
        for (String entry : entries) {
            if (name.equals(entry) || name.endsWith("_" + entry)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ registro: combate

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        Player attacker = attackerOf(event.getDamager());
        if (attacker == null || !tracked(attacker) || !(event.getEntity() instanceof Player victim)) return;
        String weapon = attacker.getInventory().getItemInMainHand().getType().name().toLowerCase(Locale.ROOT);
        log(attacker, AdminLogCategory.COMBATE, String.format(Locale.ROOT, "DANO a %s: %.1f (%s) en %s",
                victim.getName(), event.getFinalDamage(), weapon, where(victim.getLocation())));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (killer == null || !tracked(killer)) return;
        Entity victim = event.getEntity();
        String name = victim instanceof Player vp ? "jugador " + vp.getName() : victim.getType().name().toLowerCase(Locale.ROOT);
        log(killer, AdminLogCategory.COMBATE, "MATO " + name + " en " + where(victim.getLocation()));
    }

    private static Player attackerOf(Entity damager) {
        if (damager instanceof Player player) return player;
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) return shooter;
        return null;
    }

    // ------------------------------------------------------------------ registro: teleports

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Player p = event.getPlayer();
        if (!tracked(p)) return;
        Location to = event.getTo();
        String near = "";
        if (to.getWorld() != null) {
            for (Player other : to.getWorld().getPlayers()) {
                if (!other.equals(p) && other.getLocation().distanceSquared(to) <= 25.0) {
                    near = ", cerca de " + other.getName();
                    break;
                }
            }
        }
        log(p, AdminLogCategory.TELEPORTS, "TP " + where(event.getFrom()) + " -> " + where(to)
                + " (" + event.getCause().name().toLowerCase(Locale.ROOT) + ")" + near);
    }

    // ------------------------------------------------------------------ utilidades

    private static String where(Location l) {
        if (l == null) return "(sin ubicacion)";
        String world = l.getWorld() != null ? l.getWorld().getName() : "?";
        return String.format(Locale.ROOT, "%s %d,%d,%d", world, l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    private static String describe(ItemStack item) {
        return item.getType().name().toLowerCase(Locale.ROOT) + " x" + item.getAmount();
    }
}
