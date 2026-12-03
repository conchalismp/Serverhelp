package dev.serverhelp;

import dev.serverhelp.admin.AdminCommand;
import dev.serverhelp.admin.AdminListener;
import dev.serverhelp.admin.AdminManager;
import dev.serverhelp.helpop.HelpOpCommand;
import dev.serverhelp.helpop.HelpOpListener;
import dev.serverhelp.helpop.HelpOpManager;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;

public final class ServerHelpPlugin extends JavaPlugin {

    private Messages messages;
    private LogService logs;
    private PlayerList adminList = new PlayerList(java.util.List.of());
    private PlayerList helperList = new PlayerList(java.util.List.of());
    private AdminManager admin;
    private HelpOpManager helpop;
    private DiscordService discord;
    private AdminListener adminListener;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        messages = new Messages(this);
        messages.load();
        logs = new LogService(this);
        discord = new DiscordService(this);
        rebuildLists();

        admin = new AdminManager(this);
        helpop = new HelpOpManager(this);

        getServer().getPluginManager().registerEvents(adminListener = new AdminListener(this), this);
        getServer().getPluginManager().registerEvents(new HelpOpListener(this), this);

        AdminCommand adminCommand = new AdminCommand(this);
        Objects.requireNonNull(getCommand("admin")).setExecutor(adminCommand);
        Objects.requireNonNull(getCommand("admin")).setTabCompleter(adminCommand);

        HelpOpCommand helpOpCommand = new HelpOpCommand(this);
        Objects.requireNonNull(getCommand("helpop")).setExecutor(helpOpCommand);
        Objects.requireNonNull(getCommand("helpop")).setTabCompleter(helpOpCommand);

        Objects.requireNonNull(getCommand("reglas")).setExecutor(new RulesCommand(this));

        admin.restartBar();
        helpop.start();
        discord.start();
        logs.cleanup(getConfig().getInt("logs.retention-days", 0));

        // Por si el plugin se cargo con jugadores dentro (/reload) o quedo algo pendiente.
        for (Player p : getServer().getOnlinePlayers()) {
            admin.restoreIfPending(p);
        }
        getLogger().info("ServerHelp activado.");
    }

    @Override
    public void onDisable() {
        // Orden importante: primero restaurar admins y cerrar tickets (escriben logs), al final cerrar los logs.
        if (admin != null) admin.stop();
        if (helpop != null) helpop.stop();
        if (discord != null) discord.stop();
        if (logs != null) logs.shutdown();
    }

    public void reloadAll() {
        reloadConfig();
        messages.load();
        rebuildLists();
        adminListener.reloadSettings();
        admin.restartBar();
        admin.enforceWhitelist();
        logs.cleanup(getConfig().getInt("logs.retention-days", 0));
    }

    private void rebuildLists() {
        adminList = new PlayerList(getConfig().getStringList("admin-whitelist"));
        helperList = new PlayerList(getConfig().getStringList("helpers"));
    }

    public boolean isAdminWhitelisted(Player p) {
        return adminList.contains(p);
    }

    /** Helper = lista "helpers" del config, lista "admin-whitelist" o permiso serverhelp.helpop.staff. */
    public boolean isStaff(Player p) {
        return helperList.contains(p) || adminList.contains(p) || p.hasPermission("serverhelp.helpop.staff");
    }

    public Messages messages() { return messages; }
    public LogService logs() { return logs; }
    public DiscordService discord() { return discord; }
    public AdminManager admin() { return admin; }
    public HelpOpManager helpop() { return helpop; }
}
