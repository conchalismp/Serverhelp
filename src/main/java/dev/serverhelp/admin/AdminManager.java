package dev.serverhelp.admin;

import dev.serverhelp.AdminLogCategory;
import dev.serverhelp.ServerHelpPlugin;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Modo administrador.
 *
 * Al entrar: guarda TODO el estado del jugador en plugins/ServerHelp/data/admins/UUID.yml
 * (en disco, antes de tocar nada), limpia al jugador y le da op.
 * Al salir: restaura el estado, devuelve el op a su valor original y borra el archivo.
 *
 * Mientras el archivo exista, el jugador se considera "pendiente de restaurar": si el servidor
 * se cae o el jugador se desconecta, se restaura en el siguiente join.
 */
public final class AdminManager {

    private final ServerHelpPlugin plugin;
    private final Set<UUID> active = ConcurrentHashMap.newKeySet();
    /** Jugadores que el propio plugin esta restaurando (sus teleports/gamemode no se registran como acciones). */
    private final Set<UUID> restoring = ConcurrentHashMap.newKeySet();
    private final java.util.Map<UUID, Long> since = new ConcurrentHashMap<>();
    private final Path dataDir;
    private BukkitTask barTask;

    public AdminManager(ServerHelpPlugin plugin) {
        this.plugin = plugin;
        this.dataDir = plugin.getDataFolder().toPath().resolve("data").resolve("admins");
        try {
            Files.createDirectories(dataDir);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "No se pudo crear la carpeta de datos de admins", e);
        }
    }

    public boolean isActive(Player player) {
        return active.contains(player.getUniqueId());
    }

    public boolean isRestoring(Player player) {
        return restoring.contains(player.getUniqueId());
    }

    private Path file(UUID id) {
        return dataDir.resolve(id + ".yml");
    }

    // ------------------------------------------------------------------ action bar

    public void restartBar() {
        if (barTask != null) barTask.cancel();
        long interval = Math.max(5L, plugin.getConfig().getLong("admin-mode.actionbar-interval-ticks", 20L));
        Component bar = plugin.messages().plain("admin-actionbar");
        barTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (active.isEmpty()) return;
            for (UUID id : active) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) p.sendActionBar(bar);
            }
        }, 20L, interval);
    }

    // ------------------------------------------------------------------ entrar

    public boolean enter(Player p) {
        UUID id = p.getUniqueId();
        if (active.contains(id)) return false;

        Path file = file(id);
        // Datos de una sesion anterior sin restaurar: nunca se sobrescriben.
        if (Files.exists(file) && !restore(p, file)) {
            p.sendMessage(plugin.messages().get("admin-pending-restore-failed"));
            return false;
        }

        String where = describe(p.getLocation());
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.set("name", p.getName());
            y.set("savedAt", System.currentTimeMillis());
            y.set("wasOp", p.isOp());
            y.set("inventory", encode(p.getInventory().getContents()));
            y.set("enderchest", encode(p.getEnderChest().getContents()));
            y.set("level", p.getLevel());
            y.set("exp", (double) p.getExp());
            y.set("health", p.getHealth());
            y.set("food", p.getFoodLevel());
            y.set("saturation", (double) p.getSaturation());
            y.set("exhaustion", (double) p.getExhaustion());
            y.set("fireTicks", p.getFireTicks());
            y.set("gamemode", p.getGameMode().name());
            y.set("allowFlight", p.getAllowFlight());
            y.set("flying", p.isFlying());
            y.set("location", p.getLocation());
            y.set("effects", new ArrayList<>(p.getActivePotionEffects()));
            saveAtomically(y.saveToString(), file);
        } catch (Exception ex) {
            plugin.getLogger().log(Level.SEVERE, "No se pudo guardar el estado de " + p.getName() + "; modo admin cancelado", ex);
            p.sendMessage(plugin.messages().get("admin-enter-failed"));
            return false;
        }

        // El estado ya esta a salvo en disco: ahora se limpia al jugador.
        p.setItemOnCursor(null);
        p.getInventory().clear();
        p.getInventory().setArmorContents(new ItemStack[4]);
        p.getInventory().setItemInOffHand(null);
        p.getEnderChest().clear();
        p.setLevel(0);
        p.setExp(0f);
        for (PotionEffect effect : new ArrayList<>(p.getActivePotionEffects())) {
            p.removePotionEffect(effect.getType());
        }
        AttributeInstance maxHealth = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(maxHealth != null ? maxHealth.getValue() : 20.0);
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setExhaustion(0f);
        p.setFireTicks(0);
        p.setFallDistance(0f);

        active.add(id);
        p.setOp(true);
        p.updateInventory();
        p.updateCommands();

        since.put(id, System.currentTimeMillis());
        plugin.logs().admin(p.getName(), AdminLogCategory.SESIONES, "ENTRO en modo admin (" + id + ") en " + where);
        plugin.getLogger().info(p.getName() + " entro en modo administrador.");
        return true;
    }

    // ------------------------------------------------------------------ salir / restaurar

    /** Sale del modo admin. Devuelve true si se restauro todo correctamente. */
    public boolean exit(Player p) {
        UUID id = p.getUniqueId();
        Path file = file(id);
        String where = describe(p.getLocation());

        if (!Files.exists(file)) {
            // Estado raro (archivo borrado a mano): al menos se quita el op.
            boolean wasActive = active.remove(id);
            if (wasActive) {
                p.setOp(false);
                p.updateCommands();
                plugin.getLogger().warning("No habia archivo de datos para " + p.getName() + "; solo se quito el op.");
            }
            return wasActive;
        }

        boolean ok = restore(p, file);
        Long start = since.remove(id);
        String duration = start == null ? "" : ", duracion " + formatDuration(System.currentTimeMillis() - start);
        plugin.logs().admin(p.getName(), AdminLogCategory.SESIONES,
                (ok ? "SALIO del modo admin" : "FALLO al salir del modo admin") + " (" + id + ") en " + where + duration);
        if (ok) plugin.getLogger().info(p.getName() + " salio del modo administrador.");
        return ok;
    }

    /** Al conectarse: si quedo un modo admin sin cerrar (caida, crash...), se restaura. */
    public void restoreIfPending(Player p) {
        Path file = file(p.getUniqueId());
        if (active.contains(p.getUniqueId()) || !Files.exists(file)) return;
        boolean ok = restore(p, file);
        plugin.logs().admin(p.getName(), AdminLogCategory.SESIONES,
                (ok ? "RESTAURADO tras cierre inesperado" : "FALLO al restaurar tras cierre inesperado") + " (" + p.getUniqueId() + ")");
        p.sendMessage(plugin.messages().get(ok ? "admin-restored-after-crash" : "admin-restore-failed"));
    }

    /**
     * Restaura el estado guardado. Lo PRIMERO que hace es quitar/devolver el op (seguridad).
     * Si algo falla, el archivo NO se borra para poder recuperarlo a mano o reintentar.
     */
    private boolean restore(Player p, Path file) {
        restoring.add(p.getUniqueId());
        try {
            return doRestore(p, file);
        } finally {
            restoring.remove(p.getUniqueId());
        }
    }

    private boolean doRestore(Player p, Path file) {
        UUID id = p.getUniqueId();
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
        } catch (Exception ex) {
            plugin.getLogger().log(Level.SEVERE, "No se pudo leer " + file + " de " + p.getName(), ex);
            active.remove(id);
            p.setOp(false);
            p.updateCommands();
            return false;
        }

        p.setOp(y.getBoolean("wasOp", false));

        ItemStack[] inventory;
        ItemStack[] enderChest;
        try {
            inventory = decode(y.getString("inventory"));
            enderChest = decode(y.getString("enderchest"));
        } catch (Exception ex) {
            plugin.getLogger().log(Level.SEVERE, "Datos de inventario ilegibles de " + p.getName() + " en " + file, ex);
            active.remove(id);
            p.updateCommands();
            return false;
        }

        try {
            p.setItemOnCursor(null);
            int invSize = p.getInventory().getContents().length;
            p.getInventory().setContents(Arrays.copyOf(inventory, invSize));
            p.getEnderChest().setContents(Arrays.copyOf(enderChest, p.getEnderChest().getSize()));

            GameMode mode;
            try {
                mode = GameMode.valueOf(y.getString("gamemode", "SURVIVAL"));
            } catch (IllegalArgumentException e) {
                mode = GameMode.SURVIVAL;
            }
            p.setGameMode(mode);

            p.setLevel(Math.max(0, y.getInt("level", 0)));
            p.setExp((float) Math.min(0.9999, Math.max(0.0, y.getDouble("exp", 0.0))));

            for (PotionEffect effect : new ArrayList<>(p.getActivePotionEffects())) {
                p.removePotionEffect(effect.getType());
            }
            List<?> effects = y.getList("effects");
            if (effects != null) {
                for (Object o : effects) {
                    if (o instanceof PotionEffect effect) p.addPotionEffect(effect);
                }
            }

            AttributeInstance maxHealth = p.getAttribute(Attribute.MAX_HEALTH);
            double max = maxHealth != null ? maxHealth.getValue() : 20.0;
            p.setHealth(Math.max(1.0, Math.min(y.getDouble("health", max), max)));
            p.setFoodLevel(y.getInt("food", 20));
            p.setSaturation((float) y.getDouble("saturation", 5.0));
            p.setExhaustion((float) y.getDouble("exhaustion", 0.0));
            p.setFireTicks(y.getInt("fireTicks", 0));

            boolean allowFlight = y.getBoolean("allowFlight", false);
            p.setAllowFlight(allowFlight);
            if (allowFlight && y.getBoolean("flying", false)) p.setFlying(true);

            if (plugin.getConfig().getBoolean("admin-mode.restore-location", true)) {
                Location location = y.getLocation("location");
                if (location != null && location.getWorld() != null) {
                    p.teleport(location);
                }
            }

            p.updateInventory();
            p.updateCommands();
        } catch (Exception ex) {
            plugin.getLogger().log(Level.SEVERE, "Fallo restaurando a " + p.getName() + " (el archivo se conserva: " + file + ")", ex);
            active.remove(id);
            p.updateCommands();
            return false;
        }

        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "No se pudo borrar " + file, e);
        }
        active.remove(id);
        return true;
    }

    /** Tras /admin reload: quien ya no este en la lista blanca sale del modo admin. */
    public void enforceWhitelist() {
        for (UUID id : new ArrayList<>(active)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && !plugin.isAdminWhitelisted(p)) {
                exit(p);
                p.sendMessage(plugin.messages().get("admin-force-exited"));
            }
        }
    }

    /** Al apagar el plugin/servidor: todos los admins conectados recuperan sus cosas y pierden el op. */
    public void stop() {
        if (barTask != null) barTask.cancel();
        for (UUID id : new ArrayList<>(active)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) exit(p);
        }
    }

    public void logCommand(Player p, String command) {
        plugin.logs().admin(p.getName(), AdminLogCategory.COMANDOS, command);
    }

    // ------------------------------------------------------------------ utilidades

    private static String formatDuration(long ms) {
        long s = ms / 1000;
        return String.format("%dh %02dm %02ds", s / 3600, (s % 3600) / 60, s % 60);
    }

    private static String describe(Location l) {
        String world = l.getWorld() != null ? l.getWorld().getName() : "?";
        return String.format("%s %d,%d,%d", world, l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    private static String encode(ItemStack[] items) {
        ItemStack[] safe = new ItemStack[items.length];
        for (int i = 0; i < items.length; i++) {
            safe[i] = items[i] == null ? new ItemStack(Material.AIR) : items[i];
        }
        return Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(safe));
    }

    private static ItemStack[] decode(String base64) {
        if (base64 == null) throw new IllegalStateException("falta el campo en el archivo");
        return ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(base64));
    }

    private static void saveAtomically(String content, Path target) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
