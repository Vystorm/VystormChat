package at.esoren.vystormchat;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core._uiMethods.settings.Setting;
import Vystorm.vystorm_core._uiMethods.settings.SettingsSection;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.schedule.TaskGroup;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Vystorm Chat: channels (global, local, world, staff, trade, party, city, faction, region and own ones), private
 * messages with reply, ignore and social spy, MiniMessage formats with hover cards, item/inventory/position
 * showcase, clickable links, mentions, and moderation (anti-spam, word and link filter, mutes, clear chat, slow
 * mode, rotating chat log). Built on Vystorm Core: language files, menus, settings, config editor, task groups,
 * atomic files, regions and the trade channel.
 */
final class ChatPlugin {
    private final JavaPlugin owner;

    ChatPlugin(JavaPlugin owner) { this.owner = owner; }
    JavaPlugin owner() { return owner; }
    org.bukkit.Server getServer() { return owner.getServer(); }
    java.util.logging.Logger getLogger() { return owner.getLogger(); }
    java.io.File getDataFolder() { return owner.getDataFolder(); }
    private org.bukkit.configuration.file.YamlConfiguration recoveredConfig;
    org.bukkit.configuration.file.FileConfiguration getConfig() { return recoveredConfig == null ? owner.getConfig() : recoveredConfig; }
    void reloadConfig() { owner.reloadConfig(); }
    void saveConfig() { owner.saveConfig(); }
    boolean isEnabled() { return owner.isEnabled(); }

    private static ChatPlugin instance;

    /** The Core hub; set first thing in onEnable. */
    private API core;
    private Lang lang;
    private ChatFlags flags = ChatFlags.NONE;

    ChatFlags flags() { return flags; }
    private TaskGroup tasks;
    private Hooks hooks;
    private States states;
    private ProfileStore profiles;
    private MuteStore mutes;
    private ChatLog chatLog;
    private ChatService service;
    private PrivateMessages messages;
    private ChatConflicts conflicts;
    private Showcase showcase;
    private ChatMenu menu;
    private ChatPanels panels;
    private Reports reports;
    private ExecutorService io;
    private final Map<String, Command> aliasCommands = new HashMap<>();
    private volatile boolean enabled;

    static ChatPlugin instance() { return instance; }

    /** Minimum Vystorm Core: placeholders through api.placeholders(). */
    static final String MIN_CORE = ChatBootstrap.MIN_CORE;

    /** The Core hub, for the classes of this plugin that hold the plugin. */
    API core() { return core; }

    void onEnable() {
        core = CoreApi.api().orElseThrow();

        instance = this;
        if (!core.compat().server().hasDialogs()) getLogger().info("Native dialogs unavailable; chat prompts are used for messages, ignores and moderation.");
        owner.saveDefaultConfig();
        lang = core.lang().register(owner);
        tasks = core.tasks().of(owner, "chat");
        io = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "VystormChat-io");
            thread.setDaemon(true);
            return thread;
        });
        hooks = new Hooks(owner, core);
        states = new States(hooks, core);
        profiles = new ProfileStore(getDataFolder().toPath().resolve("players"), getLogger(), core.data().files());
        mutes = new MuteStore(getDataFolder().toPath().resolve("mutes.yml"), getLogger(), io, core.data().files());
        mutes.load();
        messageCounts = new MessageCounts(getDataFolder().toPath().resolve("message-counts.yml"), getLogger(), io, core.data().files());
        messageCounts.load();
        chatLog = new ChatLog(getDataFolder().toPath().resolve("logs"), getLogger(), ZoneId.systemDefault());
        service = new ChatService(this);
        messages = new PrivateMessages(this);
        conflicts = new ChatConflicts(getLogger());
        showcase = new Showcase();
        menu = new ChatMenu(this);
        reports = new Reports(this, new ReportStore(getDataFolder().toPath().resolve("reports.yml"), getLogger(), core.data().files()));
        announcements = new Announcements(this, getDataFolder().toPath().resolve("announcements.yml"));
        DiscordRest.userAgent = "DiscordBot (https://vystorm.net, " + owner.getDescription().getVersion() + ") VystormChat";
        discordEvents = new DiscordEvents(this);
        discord = new DiscordBridge(discordEvents, DiscordRest.jdk(java.time.Duration.ofSeconds(10)), DiscordGateway.jdk(),
                System::currentTimeMillis, null, null);
        load();
        registerTutorial();
        restoreSlowMode();
        chatLog.start();
        enabled = true;

        var manager = getServer().getPluginManager();
        manager.registerEvents(new ChatListener(this), owner);
        try {
            Class.forName("io.papermc.paper.event.player.AsyncChatEvent", false, getClass().getClassLoader());
            PaperChatListener paper = new PaperChatListener(this);
            paper.observeAcceptance();
            manager.registerEvents(paper, owner);
        } catch (ClassNotFoundException spigot) {
            manager.registerEvents(new BukkitChatListener(this), owner);
        }
        manager.registerEvents(new Menu.Clicks(tasks, core.compat().inventory()), owner);
        bubbles = new SpeechBubbles(this);
        manager.registerEvents(bubbles, owner);
        tabList = new TabList(this, new CoreLink(), () -> { var nms = NmsFakeEntries.create(getLogger()); return nms == null ? FakeEntries.NONE : nms; });
        manager.registerEvents(tabList, owner);
        tabList.configure(getConfig().getConfigurationSection("tablist"));
        tasks.timer(40L, 10L, tabList::tick);
        history = new ChatHistory();
        history.size(getConfig().getInt("chat-history.size", 100));
        hud = new ChatHud(this);
        hud.configure(getConfig().getConfigurationSection("chat-hud"));
        tasks.timer(41L, 5L, hud::tick);
        tabs = new ChatTabs(this);
        tabs.configure(getConfig().getConfigurationSection("chat-tabs"));
        tasks.timer(45L, 20L, tabs::tick);
        configureLook();
        network = new ChatNetwork(this, new CoreLink());
        network.configure(getConfig().getConfigurationSection("network-chat"));
        network.start();
        manager.registerEvents(new Showcase.Clicks(core.compat().inventory()), owner);
        TradeBridge.register(this);
        registerCommands();
        registerAliases();

        for (Player player : getServer().getOnlinePlayers()) join(player);
        // Folia: the global timers hand each player to his own thread
        tasks.timer(10L, 10L, () -> tasks.eachPlayer(p -> states.fast(List.of(p))));
        tasks.timer(40L, 100L, () -> tasks.eachPlayer(p -> states.slow(List.of(p))));
        tasks.timer(100L, 100L, profiles::flush);
        tasks.timer(1200L, 1200L, showcase::cleanup);
        tasks.timer(1200L, 1200L, messageCounts::flush);   // message-counts.yml at most once a minute
        tasks.timer(400L, 400L, announcements::tick);
        discordEvents.register();
        tasks.asyncTimer(10L, 10L, discord::pulse);
        tasks.later(1L, discord::started); // the first tick: the server has finished starting

        registerMenu();
        registerSettings();
        registerPlayerMenu();
        registerConfigEditor();
        declareSwitches(core.settings().config(), owner, lang);
        try { registerPlaceholders(core.placeholders()); }
        catch (RuntimeException failure) { getLogger().log(Level.WARNING, "Placeholders not registered", failure); }
        rankingsReady = true;
        applyRankings();
        getLogger().info("Vystorm Chat " + owner.getDescription().getVersion() + ": " + service.settings().channels.size() + " channels");
    }

    void onDisable() {
        enabled = false;
        if (panels != null) { panels.close(); panels = null; }
        if (bubbles != null) bubbles.removeAll();
        if (tabList != null) { tabList.stop(); tabList = null; }
        if (hud != null) { hud.hideAll(); hud = null; }
        if (network != null) { network.stop(); network = null; }
        tabs = null;
        if (discord != null) { discord.close(); discord = null; }
        if (service != null) service.refundPending();
        if (tasks != null) tasks.close();
        if (profiles != null) profiles.close();
        if (mutes != null) mutes.saveNow();
        if (messageCounts != null) messageCounts.saveNow();
        if (io != null) {
            io.shutdown();
            try { io.awaitTermination(5, TimeUnit.SECONDS); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
        if (chatLog != null) chatLog.close();
        if (showcase != null) showcase.clear();
    }

    void join(Player player) {
        if (profiles.get(player.getUniqueId()).recovery) lang.send(player, "profile-storage-error");
        states.join(player);
        if (tabs != null) tabs.join(player);
        if (mutes.unavailable() && player.hasPermission("vystormchat.moderate")) lang.send(player, "mute-storage-error");
    }

    /** The YAML error of config.yml found by the last load ("line L, column C: ..."), null when it parsed. */
    private String configProblem;
    private boolean configLoaded;
    private volatile boolean recoveryRequired;
    boolean recoveryRequired() { return recoveryRequired; }

    String configProblem() { return configProblem; }

    /**
     * Reads config.yml for start and reload. A file with a YAML error is never saved over (Bukkit hands back an empty
     * config, and saving the keyword defaults wrote a file with only those three keys, 1.17.1): the file stays
     * byte-identical, the error is logged once and false is returned. At start getConfig() then holds the jar defaults.
     */
    boolean readConfig() {
        configProblem = YamlCheck.problem(new java.io.File(getDataFolder(), "config.yml"));
        if (configProblem != null) {
            getLogger().severe("config.yml has a YAML error at " + configProblem + ". The file was left unchanged; "
                    + (configLoaded ? "the last working settings stay in use." : "a validated backup is required.") + " Fix it and run /vchat reload.");
            return false;
        }
        reloadConfig();
        recoveredConfig = null;
        if (Settings.addKeywordDefaults(getConfig())) saveConfig();
        return true;
    }

    org.bukkit.configuration.file.YamlConfiguration recoveryConfig(java.nio.file.Path backup) {
        var recovered = new org.bukkit.configuration.file.YamlConfiguration();
        try { recovered.load(backup.toFile()); }
        catch (Exception unavailable) {
            getLogger().severe("No working config is available. Chat is held until an administrator repairs config.yml and runs /vchat reload.");
            recovered = new org.bukkit.configuration.file.YamlConfiguration();
            for (Settings.Feature feature : Settings.Feature.values()) recovered.set(feature.path, feature == Settings.Feature.CHAT);
            recoveryRequired = true;
        }
        return recovered;
    }

    /** (Re)reads config.yml and the language files. */
    void load() {
        var backup = getDataFolder().toPath().resolve("config.last-good.yml");
        boolean valid = readConfig();
        if (!valid && configLoaded) return;
        if (valid) recoveryRequired = false;
        else recoveredConfig = recoveryConfig(backup);
        configLoaded = true;
        if (lang != null) lang.reload();
        flags = ChatFlags.register(this);
        Settings settings = new Settings(getConfig(), getLogger());
        settings.dropMissingForwards(command -> core.compat().platform().getCommandMap().getCommand(command) != null, getLogger());
        hooks.refresh();
        if (hooks.money() == null && settings.enabled(Settings.Feature.PAID_CHANNELS))
            for (Channel channel : settings.channels.values()) if (channel.cost() > 0)
                getLogger().warning("No economy provider for " + channel.id() + ": " +
                        (settings.enabled(Settings.Feature.FREE_FALLBACK) ? "messages are free." : "paid sends are suspended."));
        states.regions(settings.regionLookup);
        service.configure(settings);
        if (valid) try { core.data().files().write(backup, getConfig().saveToString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        catch (java.io.IOException failure) { getLogger().warning("Could not save last working config: " + failure.getMessage()); }
        mutes.enabled(settings.mutesEnabled);
        chatLog.configure(settings.logEnabled, settings.logMaxMegabytes, settings.logKeepDays);
        if (discord != null) {
            try { discord.configure(settings); }
            catch (RuntimeException failure) { getLogger().log(Level.WARNING, "Discord bridge not configured", failure); }
        }
        if (tabList != null) tabList.configure(getConfig().getConfigurationSection("tablist"));
        if (history != null) history.size(getConfig().getInt("chat-history.size", 100));
        if (hud != null) hud.configure(getConfig().getConfigurationSection("chat-hud"));
        if (tabs != null) tabs.configure(getConfig().getConfigurationSection("chat-tabs"));
        if (tabs != null) configureLook();   // only after onEnable created the parts (load() runs first there)
        if (network != null) network.configure(getConfig().getConfigurationSection("network-chat"));
        if (rankingsReady) applyRankings();   // rankings.enabled applies on /vchat reload without a restart
    }

    // ---- ranking chat:messages (1.19.0, Core 0.67.0) ----

    /** Core capability of rankings as placeholders (Core 0.67.0). */
    static final String RANKINGS_CAPABILITY = "placeholder-rankings";
    /** Public channel messages per player (message-counts.yml). */
    private MessageCounts messageCounts;
    /** Set once the placeholders are registered at start; loads before that do not offer the ranking yet. */
    private boolean rankingsReady, rankingsRefused;

    MessageCounts messageCounts() { return messageCounts; }

    /** Offers or removes the ranking after the settings were read; nothing at all on a Core older than 0.67.0. */
    private void applyRankings() {
        if (core == null) return;
        Throwable refused = rankings(CoreApi.has(RANKINGS_CAPABILITY), owner, core::placeholders,
                service.settings().enabled(Settings.Feature.RANKINGS), () -> messageCounts, key -> lang == null ? key : lang.ref(key));
        if (refused != null && !rankingsRefused) {
            rankingsRefused = true;
            getLogger().warning("Rankings not offered: " + refused);
        }
    }

    /**
     * Declares (or removes) the ranking when Core has rankings. The class naming Core's ranking types is only loaded
     * inside this check. Returns the refusal (logged once by the caller), null when it worked or there was nothing to do.
     */
    static Throwable rankings(boolean coreHasRankings, org.bukkit.plugin.Plugin plugin,
                              java.util.function.Supplier<Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface> registry,
                              boolean on, java.util.function.Supplier<MessageCounts> counts, java.util.function.UnaryOperator<String> ref) {
        if (!coreHasRankings) return null;
        try {
            ChatRankings.apply(plugin, registry.get(), on, counts, ref);
            return null;
        } catch (RuntimeException | LinkageError refused) {
            return refused;
        }
    }

    /** Track the registration so reload only touches a changed tutorial entry. */
    private boolean tutorialRegistered;
    void registerTutorial() {
        boolean desired = getConfig().getBoolean(Settings.Feature.TUTORIAL.path, true);
        if (desired == tutorialRegistered) return;
        try {
            if (desired) core.registerTutorial(owner);
            else core.gui().unregisterMenu(owner, "tutorial");
            tutorialRegistered = desired;
        } catch (RuntimeException | LinkageError noTutorial) { getLogger().fine("Tutorial not registered: " + noTutorial); }
    }

    /** Every switch in /vadmin features with its one-line description in the admin's language. */
    static void declareSwitches(Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface config, org.bukkit.plugin.Plugin plugin, Lang lang) {
        for (Settings.Feature feature : Settings.Feature.values()) {
            config.feature(plugin, feature.path, lang.ref(feature.label()), lang.ref(feature.description()));
            if (feature.needsRestart()) config.activation(plugin, feature.path, Vystorm.vystorm_core._uiMethods.settings.SettingPolicy.Activation.RESTART);
        }
        // the Discord rows of /vadmin config that are no switches (webhook URLs and the token are secrets: never listed)
        for (String[] row : DISCORD_ROWS) config.label(plugin, row[0], lang.ref("discord.config." + row[1]), lang.ref("discord.config." + row[1] + "-desc"));
        config.range(plugin, "discord.queue-size", 10, 5000, 10);
    }

    /** config.yml path, language key below discord.config. */
    static final String[][] DISCORD_ROWS = {
            {"discord.avatar", "avatar"}, {"discord.webhook-name", "webhook-name"}, {"discord.queue-size", "queue-size"},
            {"discord.blocked-users", "blocked-users"}, {"discord.bot.format", "format"}, {"discord.invite.link", "invite-link"}};

    /** The command trees, registered once; commands of switched-off features stay out of help and tab completion (asked live). */
    private void registerCommands() {
        for (var spec : Commands.specs(this)) core.command().register(owner, lang(), spec);
    }

    /** The namespace {@code chat}; every value reads the immutable snapshots of the chat thread, so all are async-safe. */
    void registerPlaceholders(Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface registry) {
        ChatPlaceholders.register(registry, owner, new ChatPlaceholders.Source() {
            @Override public Settings settings() { return service == null ? null : service.settings(); }
            @Override public Profile profile(java.util.UUID player) { return profiles == null ? null : profiles.cached(player); }
            @Override public PlayerState state(java.util.UUID player) { return states == null ? null : states.get(player); }
            @Override public MuteStore.Mute mute(java.util.UUID player, long now) { return mutes == null ? null : mutes.active(player, now); }
            @Override public java.util.UUID partner(java.util.UUID player) { return messages == null ? null : messages.partner(player); }
        }, key -> lang == null ? key : lang.ref(key));
    }

    /**
     * Reload command: config, language, new channel commands, settings page. Help and tab completion ask the switches
     * live; the command list is sent again on every reload because new channel aliases may have been added.
     */
    void reload() {
        load();
        registerTutorial();
        reports.store().reloadIfRepaired();
        mutes.reloadIfRepaired();
        registerAliases();
        registerSettings();
        try { core.command().refresh(); }
        catch (RuntimeException failure) { getLogger().log(Level.WARNING, "Command list not sent again", failure); }
    }

    // ------------------------------------------------------------------ accessors

    Lang lang() { return lang; }

    TaskGroup tasks() { return tasks; }

    Hooks hooks() { return hooks; }

    States states() { return states; }

    ProfileStore profiles() { return profiles; }

    MuteStore mutes() { return mutes; }

    ChatLog chatLog() { return chatLog; }

    ChatService service() { return service; }

    PrivateMessages messages() { return messages; }

    Showcase showcase() { return showcase; }

    ChatMenu menu() { return menu; }
    boolean openPanel(Player player, String name, String arg) {
        return panels != null && panels.open(player, name, arg);
    }
    /** Keeps an accepted channel message for the chat HUD and the history screen. Any thread; nothing happens while both are off. */
    void recordHistory(Delivery delivery) {
        ChatNetwork relay = network;
        if (relay != null) relay.after(delivery);
        ChatTabs chatTabs = tabs;
        if (chatTabs != null && chatTabs.active()) {
            java.util.Set<String> keys = chatTabs.keys(delivery.channel);
            UUID sender = delivery.sender.getUniqueId();
            for (var viewer : delivery.reach.entrySet())
                if (viewer.getValue() == Visibility.Reach.NORMAL)
                    chatTabs.arrived(viewer.getKey(), keys, false, delivery.mentions(viewer.getKey()), viewer.getKey().equals(sender));
            for (UUID id : delivery.reach.keySet()) { Player p = getServer().getPlayer(id); if (p != null) tasks.entity(p, () -> tabsChanged(p)); }
        }
        ChatHistory store = history;
        Settings current = service == null ? null : service.settings();
        if (store == null || current == null || !recording(current)) return;
        String text = delivery.discordText();
        UUID sender = delivery.sender.getUniqueId();
        for (var viewer : delivery.reach.entrySet()) {
            if (viewer.getValue() != Visibility.Reach.NORMAL) continue;
            UUID id = viewer.getKey();
            Profile profile = profiles.cached(id);
            String focus = profile == null || profile.focus().isEmpty() ? current.defaultChannel : profile.focus();
            store.add(id, new ChatHistory.Entry(delivery.time, delivery.channel.id(), delivery.sender.getName(), text, delivery.mentions(id), id.equals(sender)), focus);
        }
    }

    /** The history keeps lines while the HUD, the history screen or the chat tabs (replay when switching) need them. */
    static boolean recording(Settings settings) {
        return settings.active(Settings.Feature.CHAT_HUD) || settings.active(Settings.Feature.CHAT_HISTORY) || settings.active(Settings.Feature.CHAT_TABS);
    }

    /** A line that did not pass the chat pipeline (network, Discord) for one viewer's history. Any thread. */
    void recordLine(UUID viewer, String channel, String name, String text) {
        ChatHistory store = history;
        Settings current = service == null ? null : service.settings();
        if (store == null || current == null || !recording(current)) return;
        Profile profile = profiles.cached(viewer);
        String focus = profile == null || profile.focus().isEmpty() ? current.defaultChannel : profile.focus();
        store.add(viewer, new ChatHistory.Entry(System.currentTimeMillis(), channel, name, text, false, false), focus);
    }

    /** The chat tabs changed for this player: the dock tile mirrors them. Server thread. */
    void tabsChanged(Player player) {
        if (hud != null) hud.refresh(player);
    }

    /** Keeps a private message for both sides (their private tab). Any thread. */
    void recordPrivate(CommandSender from, CommandSender to, String plain) {
        if (tabs != null) tabs.privateMessage(from, to);
        ChatHistory store = history;
        Settings current = service == null ? null : service.settings();
        if (store == null || current == null || !recording(current)) return;
        long now = System.currentTimeMillis();
        if (from instanceof Player sender) store.add(sender.getUniqueId(), new ChatHistory.Entry(now, ChatHistory.PM, to.getName(), plain, false, true), "");
        if (to instanceof Player receiver) store.add(receiver.getUniqueId(), new ChatHistory.Entry(now, ChatHistory.PM, from.getName(), plain, false, false), "");
    }

    void forgetHistory(UUID player) {
        if (history != null) history.forget(player);
        if (hud != null) hud.forget(player);
        if (tabs != null) tabs.forget(player);
    }

    void forgetPanels(java.util.UUID player) { if (panels != null) panels.forget(player); }
    Reports reports() { return reports; }
    private DiscordBridge discord;
    private DiscordEvents discordEvents;
    /** The Discord bridge; null in tests and after disable. */
    DiscordBridge discord() { return discord; }
    private Announcements announcements;
    Announcements announcements() { return announcements; }

    /**
     * Runs {@code work} on the thread that owns {@code player} (the server thread; Folia: the player's region) and
     * waits for it (at most 3 seconds). On that thread it runs directly. Returns {@code fallback} when the server is
     * stopping, the player left or the thread is too slow.
     */
    <T> T onMain(Player player, Supplier<T> work, T fallback) {
        if (ownsPlayer(player)) return work.get();
        if (!enabled) return fallback;
        try {
            var started = new java.util.concurrent.atomic.AtomicBoolean();
            Future<T> future = callFor(player, () -> started.compareAndSet(false, true) ? work.get() : fallback);
            try { return future.get(3, TimeUnit.SECONDS); }
            catch (java.util.concurrent.TimeoutException | InterruptedException stopped) {
                boolean interrupted = stopped instanceof InterruptedException;
                try {
                    if (started.compareAndSet(false, true)) { future.cancel(false); return fallback; }
                    // Once the operation started (possibly a debit), report its actual result.
                    while (true) {
                        try { return future.get(); }
                        catch (InterruptedException again) { interrupted = true; }
                    }
                } finally { if (interrupted) Thread.currentThread().interrupt(); }
            }
        } catch (Exception failed) {
            getLogger().log(Level.FINE, "Server thread did not answer in time", failed);
            return fallback;
        }
    }

    /** Whether the current thread may touch the player (always the server thread outside Folia). */
    boolean ownsPlayer(Player player) { return Vystorm.vystorm_core.schedule.TaskGroup.owns(player); }

    /** {@code work} on the player's thread through Core's task group (replaces callSyncMethod, Folia-safe). */
    <T> Future<T> callFor(Player player, Supplier<T> work) { return tasks.call(player, work); }

    // ------------------------------------------------------------------ feature switches

    /** Whether the feature is switched off in config.yml (read on every call, so a reload applies at once). */
    ChatConflicts conflicts() { return conflicts; }

    boolean off(Settings.Feature feature) { return !service.settings().enabled(feature); }

    /** True when the feature is switched off; the sender is told so. */
    boolean refuse(CommandSender to, Settings.Feature feature) {
        if (!off(feature)) return false;
        lang.send(to, "feature-off");
        return true;
    }

    // ------------------------------------------------------------------ actions shared by commands and menus

    /** A new profile starts in the default channel. A lost or hidden focus requires a new selection. */
    Channel focus(Player player) {
        Settings settings = service.settings();
        Profile profile = profiles.cached(player.getUniqueId());
        if (profile == null || profile.recovery) return null;
        Channel channel = profile.focus().isEmpty() ? settings.defaultChannel() : settings.channel(profile.focus());
        return channel != null && channel.writable(player::hasPermission) && ChatService.listens(settings, profile, channel) ? channel : null;
    }

    void focus(Player player, Channel channel) { focus(player, channel, true); }

    /** Sets the write channel; false (and the reason told) when the player may not write there. */
    boolean focus(Player player, Channel channel, boolean announce) {
        PlayerState state = states.get(player.getUniqueId());
        if (state == null) state = states.join(player);
        if (off(Settings.Feature.FAMILY_LINKS) && ChatService.familyLink(channel)) {
            // name the switch, as sending into the channel does (the admin needs to find it)
            lang.send(player, "feature-needs", "switch", Settings.Feature.FAMILY_LINKS.path, "name", lang.plain(player, Settings.Feature.FAMILY_LINKS.label()));
            return false;
        }
        String problem = service.writeProblem(channel, state, player);
        if (problem != null) { lang.send(player, problem, "channel", channel.label(lang, lang.language(player))); return false; }
        Profile profile = profiles.get(player.getUniqueId());
        profile.focus(channel.id());
        if (!profile.listening(channel)) profile.listen(channel, true);
        if (announce) lang.send(player, "channel-focused", "channel", channel.label(lang, lang.language(player)));
        settingsChanged(player);
        if (announce && tabs != null && tabs.active()) tabs.followFocus(player, channel);
        return true;
    }

    void listen(Player player, Channel channel, boolean on) {
        if (refuse(player, Settings.Feature.CHANNEL_CHOICE)) return;
        if (!channel.leavable()) { lang.send(player, "channel-not-leavable", "channel", channel.label(lang, lang.language(player))); return; }
        if (on && !channel.readable(player::hasPermission)) { lang.send(player, "channel-no-read", "channel", channel.label(lang, lang.language(player))); return; }
        boolean hidingFocus = !on && channel.equals(focus(player));
        profiles.get(player.getUniqueId()).listen(channel, on);
        if (hidingFocus) {
            profiles.get(player.getUniqueId()).focus(":"); // Outside the channel ID grammar: explicitly awaiting a choice.
            lang.send(player, "choose-focus");
        }
        lang.send(player, on ? "channel-shown" : "channel-hidden", "channel", channel.label(lang, lang.language(player)));
        settingsChanged(player);
    }

    /** Sends one message into a channel from a command (also /vtrade); server thread. */
    void sendTo(Player player, Channel channel, String text, ChatService.Source source) {
        ChatService.Outcome outcome = service.prepare(player, channel, text, source, new ArrayList<>(getServer().getOnlinePlayers()));
        switch (outcome) {
            case ChatService.Denied denied -> lang.send(player, denied.key(), denied.placeholders());
            case ChatService.Ignored ignored -> { }
            case ChatService.Forward forward -> service.forwarded(player, forward);
            case ChatService.Deliver deliver -> service.deliver(deliver.delivery());
        }
    }

    void openSettings(Player player) {
        if (refuse(player, Settings.Feature.CHAT)) return;
        try {
            if (!core.settings().openSection(player, "vystormchat:chat")) lang.send(player, "settings-unavailable");
        } catch (RuntimeException unavailable) {
            lang.send(player, "settings-unavailable");
        }
    }

    void toggleSpy(Player player) {
        if (refuse(player, Settings.Feature.SOCIAL_SPY)) return;
        if (!player.hasPermission("vystormchat.spy")) { lang.send(player, "no-permission"); return; }
        Profile profile = profiles.get(player.getUniqueId());
        profile.spy(!profile.spy());
        lang.send(player, profile.spy() ? "spy-on" : "spy-off");
        settingsChanged(player);
    }

    void ignoreCommand(Player player, String name, boolean ignore) {
        if (refuse(player, Settings.Feature.IGNORE)) return;
        if (name.matches("discord:[0-9]{1,20}")) {
            if (!player.hasPermission("vystormchat.ignore")) { lang.send(player, "no-permission"); return; }
            Profile profile = profiles.get(player.getUniqueId());
            String id = name.substring(8);
            boolean changed = ignore ? profile.ignoredDiscord.add(id) : profile.ignoredDiscord.remove(id);
            if (changed) profile.markDirty();
            lang.send(player, ignore ? "ignore-on" : "ignore-off", "player", name);
            return;
        }
        OfflinePlayer target = offline(name);
        if (target == null) { lang.send(player, "player-unknown", "player", name); return; }
        setIgnore(player, target, ignore);
    }

    void toggleIgnore(Player player, OfflinePlayer target) {
        setIgnore(player, target, !profiles.get(player.getUniqueId()).ignores(target.getUniqueId()));
    }

    void setIgnore(Player player, OfflinePlayer target, boolean ignore) {
        if (!player.hasPermission("vystormchat.ignore")) { lang.send(player, "no-permission"); return; }
        if (refuse(player, Settings.Feature.IGNORE)) return;
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName();
        if (target.getUniqueId().equals(player.getUniqueId())) { lang.send(player, "ignore-self"); return; }
        Profile profile = profiles.get(player.getUniqueId());
        if (ignore && !profile.ignores(target.getUniqueId()) && target.getPlayer() != null
                && target.getPlayer().hasPermission("vystormchat.ignore.exempt")) {
            lang.send(player, "ignore-exempt", "player", name);
            return;
        }
        if (!profile.setIgnore(target.getUniqueId(), ignore)) {
            lang.send(player, ignore ? "ignore-already-on" : "ignore-already-off", "player", name);
            return;
        }
        lang.send(player, ignore ? "ignore-on" : "ignore-off", "player", name);
    }

    /** A player by name: online first, then players who were on this server before (no web lookup). */
    OfflinePlayer offline(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        OfflinePlayer cached = core.compat().platform().getOfflinePlayerIfCached(name);
        return cached != null && (cached.hasPlayedBefore() || cached.isOnline()) ? cached : null;
    }

    void clearChat(CommandSender by) {
        if (refuse(by, Settings.Feature.CLEAR_CHAT)) return;
        if (!by.hasPermission("vystormchat.clearchat")) { lang.send(by, "no-permission"); return; }
        int lines = service.settings().clearLines;
        Component blank = Component.text(" ");
        for (Player player : getServer().getOnlinePlayers()) {
            if (!player.hasPermission("vystormchat.clearchat.exempt")) for (int i = 0; i < lines; i++) core.compat().platform().sendMessage(player, blank);
            lang.send(player, "chat-cleared", "player", by.getName());
        }
        lang.send(by instanceof Player ? getServer().getConsoleSender() : by, "chat-cleared", "player", by.getName());
        chatLog.log("moderation", by.getName() + " cleared the chat");
    }

    void slowMode(CommandSender by, Channel channel, int seconds) {
        if (refuse(by, Settings.Feature.SLOW_MODE)) return;
        if (!by.hasPermission("vystormchat.slowmode")) { lang.send(by, "no-permission"); return; }
        String key = channel == null ? ChatService.SLOW_ALL : channel.id();
        var values = new HashMap<>(service.slowModes());
        if (seconds == 0) values.remove(key); else values.put(key, seconds);
        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
        values.forEach(yaml::set);
        try { core.data().files().write(getDataFolder().toPath().resolve("slow-mode.yml"), yaml); }
        catch (java.io.IOException failed) { lang.send(by, "reports.result-unavailable"); return; }
        service.slowMode(channel == null ? null : channel.id(), seconds);
        String where = channel == null ? lang.plain(by, "all-channels") : channel.displayName();
        for (Player viewer : getServer().getOnlinePlayers()) {
            if (viewer == by || viewer.hasPermission("vystormchat.bypass.cooldown")) continue;
            if (channel != null && (!DiscordEvents.receives(service.settings(), channel, viewer::hasPermission,
                    viewer.getWorld().getName(), profiles.cached(viewer.getUniqueId()))
                    || service.writeProblem(channel, states.get(viewer.getUniqueId()), viewer) != null)) continue;
            slowNotice(viewer, channel);
        }
        slowNotice(by, channel);
        chatLog.log("moderation", by.getName() + " set slow mode " + seconds + "s (" + where + ")");
    }

    private void slowNotice(CommandSender to, Channel channel) {
        int effective = service.slowMode(channel == null ? null : channel.id());
        String where = channel == null ? lang.plain(to, "all-channels") : channel.displayName();
        lang.send(to, effective > 0 ? "slow-mode-on" : "slow-mode-off", "time", Durations.format(effective * 1000L), "channel", where);
        if (channel != null && service.slowMode(null) > service.slowModes().getOrDefault(channel.id(), 0))
            lang.send(to, "slow-mode-on", "time", Durations.format(effective * 1000L), "channel", lang.plain(to, "all-channels"));
        if (channel == null) for (var entry : service.slowModes().entrySet()) {
            Channel override = service.settings().channel(entry.getKey());
            if (override != null && entry.getValue() > effective && (!(to instanceof Player p)
                    || DiscordEvents.receives(service.settings(), override, p::hasPermission, p.getWorld().getName(), profiles.cached(p.getUniqueId()))))
                lang.send(to, "slow-mode-on", "time", Durations.format(entry.getValue() * 1000L), "channel", override.displayName());
        }
    }

    void restoreSlowMode() {
        var file = new java.io.File(getDataFolder(), "slow-mode.yml");
        if (!file.isFile()) return;
        var yaml = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
        for (String id : yaml.getKeys(false)) {
            int value = yaml.getInt(id);
            if (value > 0 && value <= 3600) service.slowMode(id, value);
        }
    }

    /** @param millis 0 = until unmuted */
    void mute(CommandSender by, OfflinePlayer target, long millis, String reason) {
        MuteStore.Mute existing = mutes.active(target.getUniqueId(), System.currentTimeMillis());
        if (existing != null && by instanceof Player player && by.hasPermission("vystormchat.mute") && !off(Settings.Feature.MUTES)) {
            String proposed = millis == 0 ? lang.plain(by, "permanent") : Durations.format(millis);
            String current = existing.permanent() ? lang.plain(by, "permanent") : Durations.format(existing.remaining(System.currentTimeMillis()));
            String summary = existing.name() + " — " + current + " " + existing.reason() + " → " + proposed + " " + reason;
            core.dialogs().confirm(owner, player, lang.ref("dialog.mute-title"), net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().escapeTags(summary),
                    () -> { if (existing.equals(mutes.active(target.getUniqueId(), System.currentTimeMillis()))) applyMute(by, target, millis, reason); },
                    () -> {}, Player::isOnline);
        } else applyMute(by, target, millis, reason);
    }

    boolean applyMute(CommandSender by, OfflinePlayer target, long millis, String reason) {
        if (!by.hasPermission("vystormchat.mute")) { lang.send(by, "no-permission"); return false; }
        if (refuse(by, Settings.Feature.MUTES)) return false;
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName();
        Player online = target.getPlayer();
        if (online != null && online.hasPermission("vystormchat.mute.exempt") && !(by instanceof org.bukkit.command.ConsoleCommandSender)) {
            lang.send(by, "mute-exempt", "player", name);
            return false;
        }
        long now = System.currentTimeMillis();
        MuteStore.Mute mute = new MuteStore.Mute(target.getUniqueId(), name, now, millis <= 0 ? 0 : now + millis, reason == null ? "" : reason, by.getName(), online == null && !(by instanceof org.bukkit.command.ConsoleCommandSender));
        String expiry = mute.permanent() ? "permanent" : java.time.Instant.ofEpochMilli(mute.until()).toString();
        if (!mutes.changeDurably(target.getUniqueId(), mute, moderationEvent(by, "/mute " + expiry))) {
            lang.send(by, "reports.result-unavailable");
            return false;
        }
        String time = millis <= 0 ? lang.plain(by, "permanent") : Durations.format(millis);
        String shownReason = mute.reason().isBlank() ? "-" : mute.reason();
        lang.send(by, "mute-done", "player", name, "time", time, "reason", shownReason);
        if (online != null) {
            ChatService.Denied denied = service.muted(mute, now);
            lang.send(online, denied.key(), denied.placeholders());
        }
        for (Player staff : getServer().getOnlinePlayers())
            if (staff != by && staff.hasPermission("vystormchat.notify"))
                lang.send(staff, "staff-muted", "player", name, "by", by.getName(), "time", millis <= 0 ? lang.plain(staff, "permanent") : Durations.format(millis), "reason", shownReason);
        chatLog.log("moderation", by.getName() + " muted " + name + " (" + time + "): " + shownReason);
        return true;
    }

    boolean unmute(CommandSender by, OfflinePlayer target) {
        if (!by.hasPermission("vystormchat.mute")) { lang.send(by, "no-permission"); return false; }
        if (refuse(by, Settings.Feature.MUTES)) return false;
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName();
        if (mutes.active(target.getUniqueId(), System.currentTimeMillis()) == null) { lang.send(by, "not-muted", "player", name); return false; }
        if (!mutes.changeDurably(target.getUniqueId(), null, moderationEvent(by, "/unmute"))) { lang.send(by, "reports.result-unavailable"); return false; }
        lang.send(by, "unmute-done", "player", name);
        Player online = target.getPlayer();
        if (online != null && online != by) lang.send(online, "unmuted");
        chatLog.log("moderation", by.getName() + " unmuted " + name);
        return true;
    }

    private static ReportStore.Entry moderationEvent(CommandSender by, String action) {
        UUID actor = by instanceof Player p ? p.getUniqueId() : PrivateMessages.CONSOLE;
        return new ReportStore.Entry(System.currentTimeMillis(), actor, "outcome", by.getName() + " " + action);
    }

    // ------------------------------------------------------------------ registrations with Core

    /** Channel commands from the config (/g, /l ...), added to the server's command map; existing commands win. */
    private void registerAliases() {
        var map = core.compat().platform().getCommandMap();
        var desired = new java.util.HashSet<String>();
        service.settings().channels.values().forEach(channel -> desired.addAll(channel.aliases()));
        if (!desired.containsAll(aliasCommands.keySet()) && map instanceof org.bukkit.command.SimpleCommandMap simple) {
            try {
                var field = org.bukkit.command.SimpleCommandMap.class.getDeclaredField("knownCommands");
                field.setAccessible(true);
                if (field.get(simple) instanceof Map<?, ?> known) aliasCommands.entrySet().removeIf(entry -> {
                    if (desired.contains(entry.getKey())) return false;
                    known.values().removeIf(command -> command == entry.getValue());
                    entry.getValue().unregister(simple);
                    return true;
                });
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                getLogger().warning("Could not remove retired chat aliases: " + unavailable.getMessage());
            }
        }
        for (Channel channel : service.settings().channels.values()) {
            for (String alias : channel.aliases()) {
                if (aliasCommands.containsKey(alias)) continue;
                Command command = new Command(alias, "Write in a chat channel", "/" + alias + " [message]", List.of()) {
                    @Override
                    public boolean execute(CommandSender sender, String label, String[] args) {
                        aliasCommand(sender, alias, args);
                        return true;
                    }
                };
                command.setPermission("vystormchat.use");
                aliasCommands.put(alias, command);
                if (!map.register(owner.getName().toLowerCase(Locale.ROOT), command)) {
                    getLogger().info("/" + alias + " already belongs to another plugin; use /" + owner.getName().toLowerCase(Locale.ROOT) + ":" + alias);
                }
            }
        }
    }

    String shortcut(Channel channel) {
        for (String alias : channel.aliases()) {
            Command registered = aliasCommands.get(alias);
            if (registered != null && core.compat().platform().getCommandMap().getCommand(alias) == registered) return "/" + alias;
        }
        return "/channel " + channel.id();
    }

    private void aliasCommand(CommandSender sender, String alias, String[] args) {
        if (!(sender instanceof Player player)) { lang.send(sender, "player-only"); return; }
        if (refuse(player, Settings.Feature.CHAT)) return;
        Channel channel = null;
        for (Channel candidate : service.settings().channels.values()) if (candidate.aliases().contains(alias)) channel = candidate;
        if (channel == null) { lang.send(player, "channel-unknown", "channel", alias); return; }
        if (args.length == 0) focus(player, channel);
        else sendTo(player, channel, String.join(" ", args), ChatService.Source.COMMAND);
    }

    private void registerMenu() {
        try {
            ChatPanels created = new ChatPanels(this);
            created.register();
            panels = created;
            return;
        } catch (RuntimeException failure) {
            getLogger().log(Level.FINE, "Core panels unavailable; using chest menus", failure);
        }
        try {
            core.gui().registerMenu(owner, "chat", lang.ref("vmenu-chat"), org.bukkit.Material.WRITABLE_BOOK,
                    player -> !off(Settings.Feature.CHAT_MENU) && player.hasPermission("vystormchat.use"), menu::open,
                    Vystorm.vystorm_core._uiMethods.menu.MenuCategory.COMMUNITY.group(), lang.ref("vmenu-chat-desc"));
        } catch (RuntimeException failure) {
            getLogger().log(Level.FINE, "No Core main menu entry", failure);
        }
    }

    private void registerPlayerMenu() {
        ChatMenuEntries.register(this);
    }

    /** Personal settings in /vsettings: sounds, timestamps, private messages and one toggle per channel. */
    private SpeechBubbles bubbles;
    private TabList tabList;
    private ChatHistory history;
    private ChatHud hud;
    private ChatTabs tabs;
    private final ChatLookLink look = new ChatLookLink();
    private ChatNetwork network;
    /** The chat tabs (1.25.0); null in tests and after disable. */
    ChatTabs tabs() { return tabs; }

    /** Core's Vystorm chat look (1.26.0). */
    ChatLookLink look() { return look; }

    private void configureLook() {
        look.configure(owner, getConfig().getBoolean("chat-look.enabled", true), player -> {
            if (tabs != null) tabs.lookChanged(player);
        }, getLogger());
    }
    /** Network chat (1.25.0); null in tests and after disable. */
    ChatNetwork network() { return network; }
    ChatHistory history() { return history; }
    ChatHud hud() { return hud; }
    SpeechBubbles bubbles() { return bubbles; }

    private void registerSettings() {
        try {
            var settingsApi = core.settings();
            // only our own section: the config editor's sections belong to this plugin too and must stay
            if (settingsApi instanceof Vystorm.vystorm_core._uiMethods.settings.SettingsRegistry registry) registry.unregister(owner, "chat");
            Settings current = service.settings();
            if (!current.enabled(Settings.Feature.CHAT)) return;
            List<Setting> list = new ArrayList<>();
            if (current.enabled(Settings.Feature.MENTIONS)) list.add(Setting.toggle("mention-sound", lang.ref("settings.mention-sound"), lang.ref("settings.mention-sound-desc"),
                    p -> profiles.get(p.getUniqueId()).mentionSound(), (p, v) -> { profiles.get(p.getUniqueId()).mentionSound(v); return null; }));
            if (current.keywordsEnabled) list.add(Setting.toggle("keyword-sound", lang.ref("settings.keyword-sound"), lang.ref("settings.keyword-sound-desc"),
                    p -> profiles.get(p.getUniqueId()).keywordSound(), (p, v) -> { profiles.get(p.getUniqueId()).keywordSound(v); return null; }));
            if (current.active(Settings.Feature.CHAT_HUD)) list.add(Setting.toggle("chat-hud", lang.ref("settings.chat-hud"), lang.ref("settings.chat-hud-desc"),
                    p -> profiles.get(p.getUniqueId()).hud(), (p, v) -> { profiles.get(p.getUniqueId()).hud(v); if (!v && hud != null) hud.hide(p); return null; }));
            if (current.mentionsEnabled && current.mentionActionBar) list.add(Setting.toggle("mention-bar", lang.ref("settings.mention-bar"), lang.ref("settings.mention-bar-desc"),
                    p -> profiles.get(p.getUniqueId()).mentionBar(), (p, v) -> { profiles.get(p.getUniqueId()).mentionBar(v); return null; }));
            if (current.enabled(Settings.Feature.PRIVATE_MESSAGES)) list.add(Setting.toggle("message-sound", lang.ref("settings.message-sound"), lang.ref("settings.message-sound-desc"),
                    p -> profiles.get(p.getUniqueId()).messageSound(), (p, v) -> { profiles.get(p.getUniqueId()).messageSound(v); return null; }));
            if (bubbles != null && bubbles.enabled()) list.add(Setting.toggle("bubbles", lang.ref("settings.bubbles"), lang.ref("settings.bubbles-desc"),
                    p -> bubbles.wants(p), (p, v) -> { bubbles.setWants(p, v); return null; }));
            if (current.enabled(Settings.Feature.TIMESTAMPS)) list.add(Setting.toggle("timestamps", lang.ref("settings.timestamps"), lang.ref("settings.timestamps-desc"),
                    p -> profiles.get(p.getUniqueId()).timestamps(), (p, v) -> { profiles.get(p.getUniqueId()).timestamps(v); return null; }));
            if (current.enabled(Settings.Feature.PRIVATE_MESSAGES)) list.add(Setting.toggle("allow-messages", lang.ref("settings.allow-messages"), lang.ref("settings.allow-messages-desc"),
                    p -> profiles.get(p.getUniqueId()).allowMessages(), (p, v) -> { profiles.get(p.getUniqueId()).allowMessages(v); return null; }));
            if (current.enabled(Settings.Feature.SOCIAL_SPY)) list.add(Setting.toggle("spy", lang.ref("settings.spy"), lang.ref("settings.spy-desc"),
                    p -> profiles.get(p.getUniqueId()).spy(), (p, v) -> { profiles.get(p.getUniqueId()).spy(v); return null; }).permission("vystormchat.spy"));
            for (Channel channel : service.settings().channels.values()) {
                if (!channel.leavable() || list.size() >= 47 || !current.enabled(Settings.Feature.CHANNEL_CHOICE)) continue;
                // shipped channels have translated labels, own channels show their display name
                String label = lang.has("settings.show." + channel.id()) ? lang.ref("settings.show." + channel.id()) : channel.displayName();
                Setting toggle = Setting.toggle("show-" + channel.id(), label,
                        lang.ref("settings.show-channel-desc"),
                        p -> profiles.get(p.getUniqueId()).listening(channel),
                        (p, v) -> { listen(p, channel, v); return null; });
                list.add(channel.readPermission().isEmpty() ? toggle : toggle.permission(channel.readPermission()));
            }
            settingsApi.register(owner, SettingsSection.player("chat", lang.ref("settings.title"), lang.ref("settings.desc"), list));
        } catch (RuntimeException failure) {
            getLogger().log(Level.WARNING, "Could not register the chat settings in /vsettings", failure);
        }
    }

    void settingsChanged(Player player) {
        try { core.settings().changed(player); } catch (RuntimeException ignored) { }
    }

    private void registerConfigEditor() {
        core.settings().config().register(owner, "config.yml", this::reload);
        // secret by name in Core's editor already (token, webhook); hidden as well so no Core version ever shows them
        core.settings().config().hidden(owner, "discord.bot-token");
    }
}
