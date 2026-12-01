package dev.serverhelp;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lista de jugadores del config. Acepta UUIDs y nombres. Los nombres que ya estan en la cache
 * del servidor se convierten a UUID (asi sigue funcionando aunque el jugador cambie de nombre);
 * el resto se compara por nombre sin distinguir mayusculas.
 */
public final class PlayerList {

    private final Set<UUID> ids = ConcurrentHashMap.newKeySet();
    private final Set<String> names = ConcurrentHashMap.newKeySet();

    public PlayerList(List<String> raw) {
        for (String entry : raw) {
            if (entry == null) continue;
            String value = entry.trim();
            if (value.isEmpty()) continue;
            try {
                ids.add(UUID.fromString(value));
            } catch (IllegalArgumentException notAUuid) {
                names.add(value.toLowerCase(Locale.ROOT));
                OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(value);
                if (cached != null) {
                    ids.add(cached.getUniqueId());
                }
            }
        }
    }

    public boolean contains(Player player) {
        return ids.contains(player.getUniqueId()) || names.contains(player.getName().toLowerCase(Locale.ROOT));
    }
}
