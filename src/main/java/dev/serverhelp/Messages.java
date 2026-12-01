package dev.serverhelp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** Carga messages.yml (MiniMessage). Las claves que falten se toman del archivo por defecto del jar. */
public final class Messages {

    private final ServerHelpPlugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private YamlConfiguration yaml = new YamlConfiguration();

    public Messages(ServerHelpPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        yaml = YamlConfiguration.loadConfiguration(file);
        try (InputStream in = plugin.getResource("messages.yml")) {
            if (in != null) {
                yaml.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
            }
        } catch (IOException ignored) {
            // sin defaults: solo se usan los valores del archivo
        }
    }

    public String raw(String key) {
        String value = yaml.getString(key);
        return value != null ? value : "<red>[mensaje faltante: " + key + "]";
    }

    /** Mensaje sin prefijo. */
    public Component plain(String key, TagResolver... resolvers) {
        return mm.deserialize(raw(key), resolvers);
    }

    /** Mensaje con prefijo. */
    public Component get(String key, TagResolver... resolvers) {
        return mm.deserialize(raw("prefix") + raw(key), resolvers);
    }
}
