package dev.serverhelp;

/** Categorias del registro de acciones de los admins. Cada una es un archivo distinto. */
public enum AdminLogCategory {
    SESIONES("sesiones", "sesiones.log", true),
    COMANDOS("comandos", "comandos.log", true),
    ITEMS("items", "items.log", true),
    COMBATE("combate", "combate.log", true),
    TELEPORTS("teleports", "teleports.log", true),
    CHAT("chat", "chat.log", true),
    CONTENEDORES("contenedores", "bloques/contenedores.log", true),
    SENSIBLES("sensibles", "bloques/sensibles.log", true),
    OTROS_BLOQUES("otros-bloques", "bloques/otros.log", false);

    /** Clave usada en config.yml. */
    public final String key;
    /** Ruta del archivo dentro de la carpeta del admin / dia. */
    public final String file;
    public final boolean defaultEnabled;

    AdminLogCategory(String key, String file, boolean defaultEnabled) {
        this.key = key;
        this.file = file;
        this.defaultEnabled = defaultEnabled;
    }
}
