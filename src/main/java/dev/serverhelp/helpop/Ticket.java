package dev.serverhelp.helpop;

import java.nio.file.Path;
import java.util.UUID;

/** Un ticket de ayuda. Los campos mutables son volatile porque el chat se procesa en un hilo asincrono. */
public final class Ticket {

    public enum Status { OPEN, ACTIVE, CLOSED }

    public final int id;
    public final UUID playerId;
    public final String playerName;
    public final String message;
    public final long createdAt;
    public final Path logFile;

    public volatile Status status = Status.OPEN;
    public volatile UUID helperId;
    public volatile String helperName;

    public Ticket(int id, UUID playerId, String playerName, String message, Path logFile) {
        this.id = id;
        this.playerId = playerId;
        this.playerName = playerName;
        this.message = message;
        this.createdAt = System.currentTimeMillis();
        this.logFile = logFile;
    }
}
