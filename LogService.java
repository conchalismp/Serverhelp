package dev.serverhelp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.stream.Stream;

/**
 * Escritura de logs en segundo plano (un solo hilo, para mantener el orden y no dar lag).
 *
 *   logs/helpop/FECHA_ticket-0001_Jugador.log          un archivo por ticket
 *   logs/admin/NombreAdmin/FECHA/categoria.log          acciones de cada admin en modo admin
 *   logs/admin/NombreAdmin/FECHA/bloques/*.log          contenedores, bloques sensibles, otros
 *
 * Ademas, las acciones de admins se pueden enviar a Discord (ver DiscordService).
 */
public final class LogService {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final ServerHelpPlugin plugin;
    private final Path helpopDir;
    private final Path adminDir;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "ServerHelp-Logger");
        thread.setDaemon(true);
        return thread;
    });

    public LogService(ServerHelpPlugin plugin) {
        this.plugin = plugin;
        Path logs = plugin.getDataFolder().toPath().resolve("logs");
        this.helpopDir = logs.resolve("helpop");
        this.adminDir = logs.resolve("admin");
        try {
            Files.createDirectories(helpopDir);
            Files.createDirectories(adminDir);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "No se pudieron crear las carpetas de logs", e);
        }
    }

    // ------------------------------------------------------------------ tickets

    public Path newTicketLog(int id, String playerName) {
        String safe = sanitizeName(playerName);
        return helpopDir.resolve(String.format("%s_ticket-%04d_%s.log", LocalDate.now().format(DAY), id, safe));
    }

    public void ticketLine(Path file, String tag, String text) {
        write(file, "[" + LocalDateTime.now().format(TS) + "] [" + tag + "] " + clean(text));
    }

    // ------------------------------------------------------------------ acciones de admins

    public boolean isEnabled(AdminLogCategory category) {
        return plugin.getConfig().getBoolean("admin-logs.categories." + category.key, category.defaultEnabled);
    }

    /** Registra una accion de un admin en su carpeta (y la envia a Discord si esta configurado). */
    public void admin(String adminName, AdminLogCategory category, String text) {
        if (!isEnabled(category)) return;

        Path dir = adminDir.resolve(sanitizeName(adminName));
        if (plugin.getConfig().getBoolean("admin-logs.daily-folder", true)) {
            dir = dir.resolve(LocalDate.now().format(DAY));
        }
        LocalDateTime now = LocalDateTime.now();
        String clean = clean(text);
        write(dir.resolve(category.file), "[" + now.format(TS) + "] " + clean);

        plugin.discord().enqueue(category,
                "[" + now.format(TIME) + "] [" + category.key + "] " + adminName + ": " + clean);
    }

    // ------------------------------------------------------------------ internos

    private static String sanitizeName(String name) {
        return name.replaceAll("[^A-Za-z0-9_]", "_");
    }

    /** Evita que un jugador falsifique lineas del log con saltos de linea. */
    private static String clean(String text) {
        return text.replace('\r', ' ').replace('\n', ' ');
    }

    private void write(Path file, String line) {
        try {
            executor.execute(() -> doWrite(file, line));
        } catch (RejectedExecutionException closed) {
            doWrite(file, line);
        }
    }

    private void doWrite(Path file, String line) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "No se pudo escribir en el log " + file, e);
        }
    }

    /** Borra logs con mas de {@code days} dias (y las carpetas que queden vacias). 0 = no borrar nada. */
    public void cleanup(int days) {
        if (days <= 0) return;
        Instant cutoff = Instant.now().minus(Duration.ofDays(days));
        executor.execute(() -> {
            for (Path root : List.of(helpopDir, adminDir)) {
                purge(root, cutoff);
            }
        });
    }

    private void purge(Path root, Instant cutoff) {
        try (Stream<Path> walk = Files.walk(root)) {
            // Orden inverso: primero los archivos y subcarpetas, luego sus carpetas padre.
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) {
                if (p.equals(root)) continue;
                try {
                    if (Files.isDirectory(p)) {
                        try (Stream<Path> children = Files.list(p)) {
                            if (children.findAny().isEmpty()) Files.delete(p);
                        }
                    } else if (p.getFileName().toString().endsWith(".log")
                            && Files.getLastModifiedTime(p).toInstant().isBefore(cutoff)) {
                        Files.delete(p);
                    }
                } catch (IOException ignored) {
                    // se reintenta en la proxima limpieza
                }
            }
        } catch (IOException ignored) {
            // carpeta no accesible
        }
    }

    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                plugin.getLogger().warning("Los logs tardaron demasiado en escribirse al apagar.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
