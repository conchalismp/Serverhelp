package dev.serverhelp.helpop;

import dev.serverhelp.ServerHelpPlugin;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Tickets de /helpop.
 *
 * Ciclo de vida: OPEN (esperando staff) -> ACTIVE (chat privado jugador<->helper) -> CLOSED.
 * Todo se maneja en el hilo principal salvo {@link #handleChat}, que se llama desde el hilo asincrono del chat.
 */
public final class HelpOpManager {

    private final ServerHelpPlugin plugin;

    /** Tickets no cerrados, por id. */
    private final Map<Integer, Ticket> tickets = new ConcurrentHashMap<>();
    /** Ticket abierto de cada jugador (como dueño). */
    private final Map<UUID, Ticket> byOwner = new ConcurrentHashMap<>();
    /** Participantes (jugador y helper) de cada chat privado activo. */
    private final Map<UUID, Ticket> chats = new ConcurrentHashMap<>();
    private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();

    private final Path counterFile;
    private int counter;
    private BukkitTask timeoutTask;

    public HelpOpManager(ServerHelpPlugin plugin) {
        this.plugin = plugin;
        Path dir = plugin.getDataFolder().toPath().resolve("data");
        this.counterFile = dir.resolve("ticket-counter.txt");
        try {
            Files.createDirectories(dir);
            if (Files.exists(counterFile)) {
                counter = Integer.parseInt(Files.readString(counterFile, StandardCharsets.UTF_8).trim());
            }
        } catch (IOException | NumberFormatException e) {
            plugin.getLogger().log(Level.WARNING, "No se pudo leer el contador de tickets; se empieza desde 0", e);
        }
    }

    public void start() {
        timeoutTask = Bukkit.getScheduler().runTaskTimer(plugin, this::expireOldTickets, 600L, 600L);
    }

    /** Al apagar: se cierran los tickets pendientes (quedan registrados en su log). */
    public void stop() {
        if (timeoutTask != null) timeoutTask.cancel();
        for (Ticket t : new ArrayList<>(tickets.values())) {
            closeTicket(t, plugin.messages().plain("reason-shutdown"));
        }
    }

    // ------------------------------------------------------------------ crear

    public void create(Player p, String text) {
        var cfg = plugin.getConfig();
        var msg = plugin.messages();

        if (plugin.isStaff(p)) {
            p.sendMessage(msg.get("staff-cannot-open"));
            return;
        }
        Ticket existing = byOwner.get(p.getUniqueId());
        if (existing != null) {
            p.sendMessage(msg.get("ticket-exists", idOf(existing)));
            return;
        }

        long cooldownMs = cfg.getLong("helpop.cooldown-seconds", 60L) * 1000L;
        Long last = cooldowns.get(p.getUniqueId());
        long now = System.currentTimeMillis();
        if (last != null && now - last < cooldownMs) {
            long remaining = (long) Math.ceil((cooldownMs - (now - last)) / 1000.0);
            p.sendMessage(msg.get("cooldown", Placeholder.parsed("seconds", String.valueOf(remaining))));
            return;
        }

        String message = text.trim();
        int min = cfg.getInt("helpop.min-message-length", 3);
        int max = cfg.getInt("helpop.max-message-length", 256);
        if (message.length() < min) {
            p.sendMessage(msg.get("message-too-short", Placeholder.parsed("min", String.valueOf(min))));
            return;
        }
        if (message.length() > max) {
            p.sendMessage(msg.get("message-too-long", Placeholder.parsed("max", String.valueOf(max))));
            return;
        }

        int id = nextId();
        Ticket ticket = new Ticket(id, p.getUniqueId(), p.getName(), message, plugin.logs().newTicketLog(id, p.getName()));
        tickets.put(id, ticket);
        byOwner.put(p.getUniqueId(), ticket);
        cooldowns.put(p.getUniqueId(), now);

        Location loc = p.getLocation();
        String world = loc.getWorld() != null ? loc.getWorld().getName() : "?";
        plugin.logs().ticketLine(ticket.logFile, "SYSTEM", String.format(Locale.ROOT,
                "Ticket #%d abierto por %s (%s) en %s %d,%d,%d",
                id, p.getName(), p.getUniqueId(), world, loc.getBlockX(), loc.getBlockY(), loc.getBlockZ()));
        plugin.logs().ticketLine(ticket.logFile, "PLAYER", p.getName() + ": " + message);

        int staffOnline = 0;
        for (Player s : Bukkit.getOnlinePlayers()) {
            if (!plugin.isStaff(s)) continue;
            staffOnline++;
            s.sendMessage(msg.plain("staff-new-ticket",
                    idOf(ticket),
                    Placeholder.unparsed("player", p.getName()),
                    Placeholder.unparsed("world", world),
                    Placeholder.unparsed("message", message)));
            playNotify(s);
        }

        if (staffOnline > 0) {
            p.sendMessage(msg.get("ticket-created", idOf(ticket),
                    Placeholder.parsed("staff", String.valueOf(staffOnline))));
        } else {
            p.sendMessage(msg.get("ticket-created-no-staff", idOf(ticket)));
        }
    }

    // ------------------------------------------------------------------ aceptar

    /** @param idOrNull id del ticket, o null para aceptar el mas antiguo que siga esperando. */
    public void accept(Player helper, Integer idOrNull) {
        var msg = plugin.messages();

        if (chats.containsKey(helper.getUniqueId())) {
            helper.sendMessage(msg.get("already-in-chat"));
            return;
        }

        Ticket t;
        if (idOrNull == null) {
            t = tickets.values().stream()
                    .filter(x -> x.status == Ticket.Status.OPEN)
                    .min(Comparator.comparingInt(x -> x.id))
                    .orElse(null);
        } else {
            t = tickets.get(idOrNull);
        }
        if (t == null) {
            helper.sendMessage(msg.get("ticket-not-found"));
            return;
        }
        if (t.status != Ticket.Status.OPEN) {
            helper.sendMessage(msg.get("ticket-already-taken", idOf(t),
                    Placeholder.unparsed("helper", String.valueOf(t.helperName))));
            return;
        }

        Player owner = Bukkit.getPlayer(t.playerId);
        if (owner == null) {
            closeTicket(t, msg.plain("reason-owner-quit"));
            helper.sendMessage(msg.get("ticket-not-found"));
            return;
        }

        t.helperId = helper.getUniqueId();
        t.helperName = helper.getName();
        t.status = Ticket.Status.ACTIVE;
        chats.put(owner.getUniqueId(), t);
        chats.put(helper.getUniqueId(), t);

        plugin.logs().ticketLine(t.logFile, "SYSTEM",
                "Ticket aceptado por " + helper.getName() + " (" + helper.getUniqueId() + "). Chat privado iniciado.");

        owner.sendMessage(msg.plain("chat-started-player", idOf(t),
                Placeholder.unparsed("helper", helper.getName())));
        helper.sendMessage(msg.plain("chat-started-helper", idOf(t),
                Placeholder.unparsed("player", owner.getName())));

        for (Player s : Bukkit.getOnlinePlayers()) {
            if (s.equals(helper) || !plugin.isStaff(s)) continue;
            s.sendMessage(msg.get("staff-ticket-taken", idOf(t), Placeholder.unparsed("helper", helper.getName())));
        }
    }

    // ------------------------------------------------------------------ chat privado

    /**
     * Llamado desde el hilo asincrono del chat.
     * @return true si el mensaje pertenecia a un chat privado (hay que cancelar el chat publico).
     */
    public boolean handleChat(Player sender, String text) {
        Ticket t = chats.get(sender.getUniqueId());
        if (t == null || t.status != Ticket.Status.ACTIVE) return false;

        boolean fromOwner = t.playerId.equals(sender.getUniqueId());
        UUID otherId = fromOwner ? t.helperId : t.playerId;
        Player other = otherId != null ? Bukkit.getPlayer(otherId) : null;

        Component line = plugin.messages().plain(fromOwner ? "chat-format-player" : "chat-format-helper",
                idOf(t),
                Placeholder.unparsed("name", sender.getName()),
                Placeholder.unparsed("message", text));

        sender.sendMessage(line);
        if (other != null) other.sendMessage(line);

        plugin.logs().ticketLine(t.logFile, fromOwner ? "PLAYER" : "HELPER", sender.getName() + ": " + text);
        return true;
    }

    // ------------------------------------------------------------------ cerrar

    /** El jugador cierra su propio ticket. */
    public void playerClose(Player p) {
        Ticket t = byOwner.get(p.getUniqueId());
        if (t == null) {
            p.sendMessage(plugin.messages().get("no-ticket"));
            return;
        }
        closeTicket(t, byReason(p.getName()));
    }

    /** Un helper cierra el ticket indicado, o el que esta atendiendo si no indica id. */
    public void staffClose(Player staff, Integer idOrNull) {
        var msg = plugin.messages();
        Ticket t;
        if (idOrNull == null) {
            t = chats.get(staff.getUniqueId());
            if (t == null) {
                staff.sendMessage(msg.get("no-active-ticket"));
                return;
            }
        } else {
            t = tickets.get(idOrNull);
            if (t == null) {
                staff.sendMessage(msg.get("ticket-not-found"));
                return;
            }
        }
        closeTicket(t, byReason(staff.getName()));
    }

    private Component byReason(String name) {
        return plugin.messages().plain("reason-closed-by", Placeholder.unparsed("by", name));
    }

    private void closeTicket(Ticket t, Component reason) {
        if (t.status == Ticket.Status.CLOSED) return;
        t.status = Ticket.Status.CLOSED;
        tickets.remove(t.id);
        byOwner.remove(t.playerId, t);
        chats.remove(t.playerId, t);
        UUID helperId = t.helperId;
        if (helperId != null) chats.remove(helperId, t);

        plugin.logs().ticketLine(t.logFile, "SYSTEM",
                "Ticket #" + t.id + " cerrado: " + PlainTextComponentSerializer.plainText().serialize(reason));

        TagResolver[] resolvers = { idOf(t), Placeholder.component("reason", reason) };
        sendTo(t.playerId, "ticket-closed", resolvers);
        if (helperId != null) sendTo(helperId, "ticket-closed", resolvers);
    }

    // ------------------------------------------------------------------ eventos de conexion

    public void onQuit(Player p) {
        UUID id = p.getUniqueId();

        Ticket own = byOwner.get(id);
        if (own != null) {
            closeTicket(own, plugin.messages().plain("reason-owner-quit"));
        }

        Ticket asHelper = chats.get(id);
        if (asHelper != null && asHelper.status == Ticket.Status.ACTIVE && !asHelper.playerId.equals(id)) {
            requeue(asHelper, p.getName());
        }
    }

    /** Si el helper se va a mitad de un chat, el ticket vuelve a la cola para otro helper. */
    private void requeue(Ticket t, String helperName) {
        UUID oldHelper = t.helperId;
        t.status = Ticket.Status.OPEN;
        t.helperId = null;
        t.helperName = null;
        chats.remove(t.playerId, t);
        if (oldHelper != null) chats.remove(oldHelper, t);

        plugin.logs().ticketLine(t.logFile, "SYSTEM",
                "El helper " + helperName + " se desconecto. El ticket vuelve a la cola.");

        sendTo(t.playerId, "helper-left", idOf(t));
        var msg = plugin.messages();
        for (Player s : Bukkit.getOnlinePlayers()) {
            if (s.getUniqueId().equals(oldHelper) || !plugin.isStaff(s)) continue;
            s.sendMessage(msg.plain("staff-ticket-requeued", idOf(t), Placeholder.unparsed("player", t.playerName)));
            playNotify(s);
        }
    }

    public void onJoin(Player p) {
        if (!plugin.isStaff(p)) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            long pending = tickets.values().stream().filter(t -> t.status == Ticket.Status.OPEN).count();
            if (pending > 0) {
                p.sendMessage(plugin.messages().get("staff-pending-on-join",
                        Placeholder.parsed("count", String.valueOf(pending))));
            }
        }, 40L);
    }

    /** Cierra los tickets que nadie atendio dentro del tiempo configurado. */
    private void expireOldTickets() {
        long minutes = plugin.getConfig().getLong("helpop.ticket-timeout-minutes", 30L);
        if (minutes <= 0) return;
        long limit = minutes * 60_000L;
        long now = System.currentTimeMillis();
        for (Ticket t : new ArrayList<>(tickets.values())) {
            if (t.status == Ticket.Status.OPEN && now - t.createdAt > limit) {
                closeTicket(t, plugin.messages().plain("reason-timeout"));
            }
        }
    }

    // ------------------------------------------------------------------ consultas

    public void list(Player staff) {
        var msg = plugin.messages();
        List<Ticket> all = new ArrayList<>(tickets.values());
        all.sort(Comparator.comparingInt(t -> t.id));
        if (all.isEmpty()) {
            staff.sendMessage(msg.get("list-empty"));
            return;
        }
        staff.sendMessage(msg.plain("list-header"));
        long now = System.currentTimeMillis();
        for (Ticket t : all) {
            String age = age(now - t.createdAt);
            if (t.status == Ticket.Status.OPEN) {
                staff.sendMessage(msg.plain("list-entry-open", idOf(t),
                        Placeholder.unparsed("player", t.playerName),
                        Placeholder.unparsed("age", age),
                        Placeholder.unparsed("message", shorten(t.message, 60))));
            } else {
                staff.sendMessage(msg.plain("list-entry-active", idOf(t),
                        Placeholder.unparsed("player", t.playerName),
                        Placeholder.unparsed("helper", String.valueOf(t.helperName)),
                        Placeholder.unparsed("age", age)));
            }
        }
    }

    public List<String> openTicketIds() {
        List<String> ids = new ArrayList<>();
        for (Ticket t : tickets.values()) ids.add(String.valueOf(t.id));
        return ids;
    }

    // ------------------------------------------------------------------ utilidades

    private static TagResolver idOf(Ticket t) {
        return Placeholder.parsed("id", String.valueOf(t.id));
    }

    private void sendTo(UUID id, String key, TagResolver... resolvers) {
        Player p = Bukkit.getPlayer(id);
        if (p != null) p.sendMessage(plugin.messages().get(key, resolvers));
    }

    private int nextId() {
        counter++;
        try {
            Files.writeString(counterFile, String.valueOf(counter), StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "No se pudo guardar el contador de tickets", e);
        }
        return counter;
    }

    private void playNotify(Player p) {
        String key = plugin.getConfig().getString("helpop.notify-sound", "minecraft:entity.experience_orb.pickup");
        if (key == null || key.isBlank()) return;
        try {
            p.playSound(Sound.sound(Key.key(key), Sound.Source.MASTER, 1.0f, 1.0f));
        } catch (RuntimeException invalidKey) {
            // clave de sonido invalida en el config: se ignora
        }
    }

    private static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static String age(long ms) {
        long s = ms / 1000;
        if (s < 60) return s + "s";
        long m = s / 60;
        if (m < 60) return m + "min";
        return (m / 60) + "h " + (m % 60) + "min";
    }
}
