package dev.serverhelp;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.logging.Level;

/**
 * Envia las acciones de los admins a un webhook de Discord (copia fuera del servidor).
 * - En segundo plano: nunca bloquea el servidor.
 * - Agrupa varias lineas por mensaje y respeta el limite de Discord (429 / Retry-After).
 * - Si Discord falla, las lineas se reintentan despues. El log local nunca depende de Discord.
 * - Desactiva las menciones (@everyone, @here, roles) para que nadie las inyecte desde el chat.
 */
public final class DiscordService {

    private static final int MAX_QUEUE = 5000;
    private static final int MAX_CONTENT = 1800;
    private static final int MAX_LINE = 400;

    private final ServerHelpPlugin plugin;
    private final LinkedBlockingDeque<String> queue = new LinkedBlockingDeque<>(MAX_QUEUE);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private BukkitTask task;
    private volatile long blockedUntil;
    private volatile boolean warned;

    public DiscordService(ServerHelpPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> flush(3), 100L, 40L);
    }

    /** Ultimo intento de enviar lo pendiente al apagar el servidor. */
    public void stop() {
        if (task != null) task.cancel();
        flush(3);
    }

    public void enqueue(AdminLogCategory category, String line) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("discord.enabled", false)) return;
        if (!cfg.getStringList("discord.categories").contains(category.key)) return;
        String safe = line.replace("```", "'''");
        if (safe.length() > MAX_LINE) safe = safe.substring(0, MAX_LINE - 1) + "…";
        while (!queue.offerLast(safe)) {
            queue.pollFirst(); // cola llena: se descarta lo mas antiguo
        }
    }

    private static boolean validUrl(String url) {
        if (url == null) return false;
        return url.startsWith("https://discord.com/api/webhooks/")
                || url.startsWith("https://discordapp.com/api/webhooks/")
                || url.startsWith("https://canary.discord.com/api/webhooks/")
                || url.startsWith("https://ptb.discord.com/api/webhooks/");
    }

    private void flush(int maxMessages) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("discord.enabled", false)) {
            queue.clear();
            return;
        }
        String url = cfg.getString("discord.webhook-url", "");
        if (!validUrl(url)) {
            if (!queue.isEmpty() && !warned) {
                plugin.getLogger().warning("Discord activado pero discord.webhook-url no es una URL de webhook valida.");
                warned = true;
            }
            queue.clear();
            return;
        }
        warned = false;
        if (System.currentTimeMillis() < blockedUntil) return;

        String username = cfg.getString("discord.username", "ServerHelp Logs");
        for (int i = 0; i < maxMessages && !queue.isEmpty(); i++) {
            List<String> batch = new ArrayList<>();
            int length = 0;
            while (true) {
                String line = queue.pollFirst();
                if (line == null) break;
                if (!batch.isEmpty() && length + line.length() + 1 > MAX_CONTENT) {
                    queue.offerFirst(line);
                    break;
                }
                batch.add(line);
                length += line.length() + 1;
            }
            if (batch.isEmpty()) break;
            if (!send(url, username, batch)) {
                for (int j = batch.size() - 1; j >= 0; j--) queue.offerFirst(batch.get(j));
                break;
            }
        }
    }

    private boolean send(String url, String username, List<String> lines) {
        String content = "```\n" + String.join("\n", lines) + "\n```";
        String json = "{\"username\":\"" + json(username) + "\",\"content\":\"" + json(content)
                + "\",\"allowed_mentions\":{\"parse\":[]}}";
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status >= 200 && status < 300) return true;
            if (status == 429) {
                double seconds = response.headers().firstValue("Retry-After").map(Double::parseDouble).orElse(2.0);
                blockedUntil = System.currentTimeMillis() + (long) (seconds * 1000) + 500;
                return false;
            }
            if (status == 400) {
                plugin.getLogger().warning("Discord rechazo un mensaje de log (400); se descarta ese lote.");
                return true;
            }
            plugin.getLogger().warning("Discord respondio " + status + "; se reintentara en 60 s. Revisa el webhook.");
            blockedUntil = System.currentTimeMillis() + 60_000L;
            return false;
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "No se pudo contactar con Discord: " + e.getClass().getSimpleName());
            blockedUntil = System.currentTimeMillis() + 10_000L;
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String json(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.toString();
    }
}
