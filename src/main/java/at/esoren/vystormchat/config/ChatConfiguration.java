package at.esoren.vystormchat.config;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.storage.YamlCheck;

/** Validates the live YAML, recovers the last good settings and configures chat on the server thread only. Internal, not API. */
public final class ChatConfiguration {
    private final ChatPlugin plugin;

    /** Internal, not API. */
    public ChatConfiguration(ChatPlugin plugin) { this.plugin = plugin; }

    private org.bukkit.configuration.file.YamlConfiguration recoveredConfig;
    /** Internal, not API. */
    public org.bukkit.configuration.file.FileConfiguration current() { return recoveredConfig == null ? plugin.owner().getConfig() : recoveredConfig; }
    /** The YAML error of config.yml found by the last load ("line L, column C: ..."), null when it parsed. */
    private String configProblem;
    private boolean configLoaded;
    private volatile boolean recoveryRequired;
    /** Internal, not API. */
    public boolean recoveryRequired() { return recoveryRequired; }
    /** Internal, not API. */
    public String configProblem() { return configProblem; }

    /**
     * Reads config.yml for start and reload. A file with a YAML error is never saved over (Bukkit hands back an empty
     * config, and saving the keyword defaults wrote a file with only those three keys, 1.17.1): the file stays
     * byte-identical, the error is logged once and false is returned. At start plugin.getConfig() then holds the jar defaults.
     */
    boolean readConfig() {
        configProblem = YamlCheck.problem(new java.io.File(plugin.getDataFolder(), "config.yml"));
        if (configProblem != null) {
            plugin.getLogger().severe("config.yml has a YAML error at " + configProblem + ". The file was left unchanged; "
                    + (configLoaded ? "the last working settings stay in use." : "a validated backup is required.") + " Fix it and run /vchat reload.");
            return false;
        }
        plugin.reloadConfig();
        recoveredConfig = null;
        if (Settings.addKeywordDefaults(plugin.getConfig())) plugin.saveConfig();
        return true;
    }

    org.bukkit.configuration.file.YamlConfiguration recoveryConfig(java.nio.file.Path backup) {
        var recovered = new org.bukkit.configuration.file.YamlConfiguration();
        try { recovered.load(backup.toFile()); }
        catch (Exception unavailable) {
            plugin.getLogger().severe("No working config is available. Chat is held until an administrator repairs config.yml and runs /vchat reload.");
            recovered = new org.bukkit.configuration.file.YamlConfiguration();
            for (Settings.Feature feature : Settings.Feature.values()) recovered.set(feature.path, feature == Settings.Feature.CHAT);
            recoveryRequired = true;
        }
        return recovered;
    }

    /** (Re)reads config.yml and the language files. Internal, not API. */
    public Settings load() {
        var backup = plugin.getDataFolder().toPath().resolve("config.last-good.yml");
        boolean valid = readConfig();
        if (!valid && configLoaded) return null;
        if (valid) recoveryRequired = false;
        else recoveredConfig = recoveryConfig(backup);
        configLoaded = true;
        if (plugin.lang() != null) plugin.lang().reload();
        plugin.registerFlags();
        Settings settings = new Settings(plugin.getConfig(), plugin.getLogger());
        settings.dropMissingForwards(command -> plugin.core().compat().platform().getCommandMap().getCommand(command) != null, plugin.getLogger());
        plugin.hooks().refresh();
        if (plugin.hooks().money() == null && settings.enabled(Settings.Feature.PAID_CHANNELS))
            for (Channel channel : settings.channels.values()) if (channel.cost() > 0)
                plugin.getLogger().warning("No economy provider for " + channel.id() + ": " +
                        (settings.enabled(Settings.Feature.FREE_FALLBACK) ? "messages are free." : "paid sends are suspended."));
        plugin.states().regions(settings.regionLookup);
        plugin.service().configure(settings);
        if (valid) try { plugin.core().data().files().write(backup, plugin.getConfig().saveToString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        catch (java.io.IOException failure) { plugin.getLogger().warning("Could not save last working config: " + failure.getMessage()); }
        plugin.mutes().enabled(settings.mutesEnabled);
        plugin.chatLog().configure(settings.logEnabled, settings.logMaxMegabytes, settings.logKeepDays);
        return settings;
    }
}
