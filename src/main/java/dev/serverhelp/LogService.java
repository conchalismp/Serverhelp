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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.stream.Stream;

/**
 * Escritura de logs en segundo plano (un solo hilo, para mantener el orden y no dar lag).
 *   plugins/ServerHelp/logs/helpop/  -> un archivo por ticket
 *   plugins/ServerHelp/logs/admin/   -> un archivo por dia con los comandos del modo admin
 */
public final class LogService {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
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

    public Path newTicketLog(int id, String playerName) {
        String safe = playerName.replaceAll("[^A-Za-z0-9_]", "_");
        return helpopDir.resolve(String.format("%s_ticket-%04d_%s.log", LocalDate.now().format(DAY), id, safe));
    }

    public void ticketLine(Path file, String tag, String text) {
        write(file, "[" + LocalDateTime.now().format(TS) + "] [" + tag + "] " + clean(text));
    }

    public void adminLine(String text) {
        Path file = adminDir.resolve(LocalDate.now().format(DAY) + ".log");
        write(file, "[" + LocalDateTime.now().format(TS) + "] " + clean(text));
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
            Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "No se pudo escribir en el log " + file, e);
        }
    }

    /** Borra logs con mas de {@code days} dias. 0 o menos = no borrar nada. */
    public void cleanup(int days) {
        if (days <= 0) return;
        Instant cutoff = Instant.now().minus(Duration.ofDays(days));
        executor.execute(() -> {
            for (Path dir : List.of(helpopDir, adminDir)) {
                try (Stream<Path> files = Files.list(dir)) {
                    files.filter(p -> p.getFileName().toString().endsWith(".log")).forEach(p -> {
                        try {
                            if (Files.getLastModifiedTime(p).toInstant().isBefore(cutoff)) {
                                Files.deleteIfExists(p);
                            }
                        } catch (IOException ignored) {
                            // se reintenta en la proxima limpieza
                        }
                    });
                } catch (IOException ignored) {
                    // carpeta no accesible
                }
            }
        });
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
