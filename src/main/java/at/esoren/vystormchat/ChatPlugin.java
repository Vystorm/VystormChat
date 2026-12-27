package at.esoren.vystormchat;

import at.esoren.vystormchat.announcements.Announcements;
import at.esoren.vystormchat.bubbles.ChatFlags;
import at.esoren.vystormchat.bubbles.SpeechBubbles;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.ChannelActions;
import at.esoren.vystormchat.chat.ChatConflicts;
import at.esoren.vystormchat.chat.ChatListener;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.chat.Delivery;
import at.esoren.vystormchat.chat.PlayerCall;
import at.esoren.vystormchat.chat.storage.ChatLog;
import at.esoren.vystormchat.command.ChannelAliases;
import at.esoren.vystormchat.command.Commands;
import at.esoren.vystormchat.config.ChatConfiguration;
import at.esoren.vystormchat.config.ConfigRegistration;
import at.esoren.vystormchat.discord.DiscordBridge;
import at.esoren.vystormchat.discord.DiscordEvents;
import at.esoren.vystormchat.discord.DiscordGateway;
import at.esoren.vystormchat.discord.DiscordRest;
import at.esoren.vystormchat.history.ChatHistory;
import at.esoren.vystormchat.history.ChatHud;
import at.esoren.vystormchat.history.HistoryRecorder;
import at.esoren.vystormchat.integrations.ChatLookLink;
import at.esoren.vystormchat.integrations.Hooks;
import at.esoren.vystormchat.integrations.TradeBridge;
import at.esoren.vystormchat.messaging.PrivateMessages;
import at.esoren.vystormchat.moderation.Moderation;
import at.esoren.vystormchat.moderation.Reports;
import at.esoren.vystormchat.moderation.storage.MuteStore;
import at.esoren.vystormchat.moderation.storage.ReportStore;
import at.esoren.vystormchat.network.ChatNetwork;
import at.esoren.vystormchat.network.CoreLink;
import at.esoren.vystormchat.profile.PlayerActions;
import at.esoren.vystormchat.profile.States;
import at.esoren.vystormchat.profile.storage.ProfileStore;
import at.esoren.vystormchat.rankings.RankingRegistration;
import at.esoren.vystormchat.rankings.storage.MessageCounts;
import at.esoren.vystormchat.showcase.Showcase;
import at.esoren.vystormchat.tablist.FakeEntries;
import at.esoren.vystormchat.tablist.NmsFakeEntries;
import at.esoren.vystormchat.tablist.TabList;
import at.esoren.vystormchat.tabs.ChatTabs;
import at.esoren.vystormchat.ui.ChatMenu;
import at.esoren.vystormchat.ui.ChatMenuEntries;
import at.esoren.vystormchat.ui.ChatPanels;
import at.esoren.vystormchat.ui.ChatSettingsMenu;
import at.esoren.vystormchat.ui.Menu;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.schedule.TaskGroup;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Level;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Vystorm Chat: channels (global, local, world, staff, trade, party, city, faction, region and own ones), private
 * messages with reply, ignore and social spy, MiniMessage formats with hover cards, item/inventory/position
 * showcase, clickable links, mentions, and moderation (anti-spam, word and link filter, mutes, clear chat, slow
 * mode, rotating chat log). Built on Vystorm Core: language files, menus, settings, config editor, task groups,
 * atomic files, regions and the trade channel.
 * Lifecycle runs on the server thread only. Async chat uses the thread-safe snapshot and scheduling methods.
 * Internal, not API.
 */
public final class ChatPlugin {
    private final JavaPlugin owner;

    ChatPlugin(JavaPlugin owner) { this.owner = owner; }
    /** Internal, not API. */ public JavaPlugin owner() { return owner; }
    /** Internal, not API. */
    public org.bukkit.Server getServer() { return owner.getServer(); }
    /** Internal, not API. */
    public java.util.logging.Logger getLogger() { return owner.getLogger(); }
    /** Internal, not API. */
    public java.io.File getDataFolder() { return owner.getDataFolder(); }
    private final ChatConfiguration configuration = new ChatConfiguration(this);
    /** Internal, not API. */
    public org.bukkit.configuration.file.FileConfiguration getConfig() { return configuration.current(); }
    /** Internal, not API. */
    public void reloadConfig() { owner.reloadConfig(); }
    /** Internal, not API. */
    public void saveConfig() { owner.saveConfig(); }
    /** Internal, not API. */
    public boolean isEnabled() { return owner.isEnabled(); }

    /** The Core hub; set first thing in onEnable. */
    private API core;
    private Lang lang;
    private ChatFlags flags = ChatFlags.NONE;
    /** Internal, not API. */
    public void registerFlags() { flags = ChatFlags.register(this); }
    /** Internal, not API. */ public ChatFlags flags() { return flags; }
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
    private final ChannelAliases aliases = new ChannelAliases(this);
    private volatile boolean enabled;

    /** Minimum Vystorm Core: placeholders through api.placeholders(). Internal, not API. */
    public static final String MIN_CORE = ChatBootstrap.MIN_CORE;

    /** The Core hub, for the classes of this plugin that hold the plugin. Internal, not API. */
    public API core() { return core; }

    void onEnable() {
        core = CoreApi.api().orElseThrow();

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
        showcase = new Showcase(this);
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
        ChatListener.register(this, manager);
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
        aliases.registerAliases();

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

        panels = ChatSettingsMenu.registerMenu(this);
        ChatSettingsMenu.registerSettings(this);
        ChatMenuEntries.register(this);
        ConfigRegistration.registerConfigEditor(this);
        ConfigRegistration.declareSwitches(core.settings().config(), owner, lang);
        try { rankings.registerPlaceholders(core.placeholders()); }
        catch (RuntimeException failure) { getLogger().log(Level.WARNING, "Placeholders not registered", failure); }
        rankings.ready();
        getLogger().info("Vystorm Chat " + owner.getDescription().getVersion() + ": " + service.settings().channels.size() + " channels");
    }

    /**
     * Whether an open inventory is one of this plugin's chest views ([inv] showcase copy, chat menu or any later one):
     * its holder is a class of this plugin. Internal, not API.
     */
    public static boolean ownMenu(Object holder) {
        return holder != null && holder.getClass().getName().startsWith("at.esoren.vystormchat.");
    }

    void onDisable() {
        enabled = false;
        if (panels != null) { panels.close(); panels = null; }
        var inventory = core == null ? null : core.compat().inventory();
        if (inventory != null) for (Player player : getServer().getOnlinePlayers()) {
            if (!ownsPlayer(player)) continue; // Folia: players are kicked before plugins stop
            var holder = inventory.top(player.getOpenInventory()).getHolder();
            if (ownMenu(holder)) player.closeInventory();   // without the click listener the [inv] copies could be taken out
        }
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

    /** Internal, not API. */
    public void join(Player player) {
        if (profiles.get(player.getUniqueId()).recovery) lang.send(player, "profile-storage-error");
        states.join(player);
        if (tabs != null) tabs.join(player);
        if (mutes.unavailable() && player.hasPermission("vystormchat.moderate")) lang.send(player, "mute-storage-error");
    }

    /** Internal, not API. */
    public boolean recoveryRequired() { return configuration.recoveryRequired(); }
    /** Internal, not API. */
    public String configProblem() { return configuration.configProblem(); }

    /** Internal, not API. */
    public void load() {
        Settings settings = configuration.load();
        if (settings == null) return;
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
        rankings.applyRankings();   // rankings.enabled applies on /vchat reload without a restart
    }

    /** Public channel messages per player (message-counts.yml). */
    private MessageCounts messageCounts;
    private final RankingRegistration rankings = new RankingRegistration(this);
    /** Internal, not API. */ public MessageCounts messageCounts() { return messageCounts; }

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

    /** The command trees, registered once; commands of switched-off features stay out of help and tab completion (asked live). */
    private void registerCommands() {
        for (var spec : Commands.specs(this)) core.command().register(owner, lang(), spec);
    }

    /**
     * Reload command: config, language, new channel commands, settings page. Help and tab completion ask the switches
     * live; the command list is sent again on every reload because new channel aliases may have been added.
     * Internal, not API.
     */
    public void reload() {
        load();
        registerTutorial();
        reports.store().reloadIfRepaired();
        mutes.reloadIfRepaired();
        aliases.registerAliases();
        ChatSettingsMenu.registerSettings(this);
        try { core.command().refresh(); }
        catch (RuntimeException failure) { getLogger().log(Level.WARNING, "Command list not sent again", failure); }
    }

    // ------------------------------------------------------------------ accessors
    /** Internal, not API. */ public Lang lang() { return lang; }
    /** Internal, not API. */ public TaskGroup tasks() { return tasks; }
    /** Internal, not API. */ public Hooks hooks() { return hooks; }
    /** Internal, not API. */ public States states() { return states; }
    /** Internal, not API. */ public ProfileStore profiles() { return profiles; }
    /** Internal, not API. */ public MuteStore mutes() { return mutes; }
    /** Internal, not API. */ public ChatLog chatLog() { return chatLog; }
    /** Internal, not API. */ public ChatService service() { return service; }
    /** Internal, not API. */ public PrivateMessages messages() { return messages; }
    /** Internal, not API. */ public Showcase showcase() { return showcase; }
    /** Internal, not API. */ public ChatMenu menu() { return menu; }
    /** Internal, not API. */
    public boolean openPanel(Player player, String name, String arg) {
        return panels != null && panels.open(player, name, arg);
    }
    /** Internal, not API. */
    public void tabsChanged(Player player) { HistoryRecorder.tabsChanged(this, player); }
    /** Internal, not API. */
    public void recordHistory(Delivery delivery) { HistoryRecorder.recordHistory(this, delivery); }
    /** Internal, not API. */
    public void recordLine(UUID viewer, String channel, String name, String text) { HistoryRecorder.recordLine(this, viewer, channel, name, text); }
    /** Internal, not API. */
    public void recordPrivate(CommandSender from, CommandSender to, String plain) { HistoryRecorder.recordPrivate(this, from, to, plain); }
    /** Internal, not API. */
    public void forgetHistory(UUID player) { HistoryRecorder.forgetHistory(this, player); }

    /** Internal, not API. */
    public void forgetPanels(java.util.UUID player) { if (panels != null) panels.forget(player); }
    /** Internal, not API. */ public Reports reports() { return reports; }
    private DiscordBridge discord;
    private DiscordEvents discordEvents;
    /** The Discord bridge; null in tests and after disable. Internal, not API. */
    public DiscordBridge discord() { return discord; }
    private Announcements announcements;
    /** Internal, not API. */ public Announcements announcements() { return announcements; }

    /**
     * Runs {@code work} on the thread that owns {@code player} (the server thread; Folia: the player's region) and
     * waits for it (at most 3 seconds). On that thread it runs directly. Returns {@code fallback} when the server is
     * stopping, the player left or the thread is too slow.
     * Internal, not API.
     */
    public <T> T onMain(Player player, Supplier<T> work, T fallback) {
        if (ownsPlayer(player)) return work.get();
        if (!enabled) return fallback;
        return PlayerCall.await(this, player, work, fallback);
    }

    /** Whether the current thread may touch the player (always the server thread outside Folia). */
    boolean ownsPlayer(Player player) { return core.tasks().owns(player); }

    /** {@code work} on the player's thread through Core's task group (replaces callSyncMethod, Folia-safe). Internal, not API. */
    public <T> Future<T> callFor(Player player, Supplier<T> work) { return tasks.call(player, work); }

    // ------------------------------------------------------------------ feature switches
    /** Internal, not API. */ public ChatConflicts conflicts() { return conflicts; }

    /** Internal, not API. */
    public boolean off(Settings.Feature feature) { return !service.settings().enabled(feature); }

    /** True when the feature is switched off; the sender is told so. Internal, not API. */
    public boolean refuse(CommandSender to, Settings.Feature feature) {
        if (!off(feature)) return false;
        lang.send(to, "feature-off");
        return true;
    }
    /** Internal, not API. */
    public Channel focus(Player player) { return ChannelActions.focus(this, player); }
    /** Internal, not API. */
    public void focus(Player player, Channel channel) { ChannelActions.focus(this, player, channel); }
    /** Internal, not API. */
    public boolean focus(Player player, Channel channel, boolean announce) { return ChannelActions.focus(this, player, channel, announce); }
    /** Internal, not API. */
    public void listen(Player player, Channel channel, boolean on) { ChannelActions.listen(this, player, channel, on); }
    /** Internal, not API. */
    public void sendTo(Player player, Channel channel, String text, ChatService.Source source) { ChannelActions.sendTo(this, player, channel, text, source); }
    /** Internal, not API. */
    public void openSettings(Player player) { PlayerActions.openSettings(this, player); }
    /** Internal, not API. */
    public void toggleSpy(Player player) { PlayerActions.toggleSpy(this, player); }
    /** Internal, not API. */
    public void ignoreCommand(Player player, String name, boolean ignore) { PlayerActions.ignoreCommand(this, player, name, ignore); }
    /** Internal, not API. */
    public void toggleIgnore(Player player, OfflinePlayer target) { PlayerActions.toggleIgnore(this, player, target); }
    /** Internal, not API. */
    public void setIgnore(Player player, OfflinePlayer target, boolean ignore) { PlayerActions.setIgnore(this, player, target, ignore); }
    /** Internal, not API. */
    public OfflinePlayer offline(String name) { return PlayerActions.offline(this, name); }
    /** Internal, not API. */
    public void clearChat(CommandSender by) { Moderation.clearChat(this, by); }
    /** Internal, not API. */
    public void slowMode(CommandSender by, Channel channel, int seconds) { Moderation.slowMode(this, by, channel, seconds); }
    void restoreSlowMode() { Moderation.restoreSlowMode(this); }
    /** Internal, not API. */
    public void mute(CommandSender by, OfflinePlayer target, long millis, String reason) { Moderation.mute(this, by, target, millis, reason); }
    /** Internal, not API. */
    public boolean applyMute(CommandSender by, OfflinePlayer target, long millis, String reason) { return Moderation.applyMute(this, by, target, millis, reason); }
    /** Internal, not API. */
    public boolean unmute(CommandSender by, OfflinePlayer target) { return Moderation.unmute(this, by, target); }
    /** Internal, not API. */
    public String shortcut(Channel channel) { return aliases.shortcut(channel); }

    private SpeechBubbles bubbles;
    private TabList tabList;
    private ChatHistory history;
    private ChatHud hud;
    private ChatTabs tabs;
    private final ChatLookLink look = new ChatLookLink();
    private ChatNetwork network;
    /** The chat tabs (1.25.0); null in tests and after disable. Internal, not API. */
    public ChatTabs tabs() { return tabs; }

    /** Core's Vystorm chat look (1.26.0). Internal, not API. */
    public ChatLookLink look() { return look; }

    private void configureLook() {
        look.configure(owner, getConfig().getBoolean("chat-look.enabled", true), player -> {
            if (tabs != null) tabs.lookChanged(player);
        }, getLogger());
    }
    /** Network chat (1.25.0); null in tests and after disable. Internal, not API. */
    public ChatNetwork network() { return network; }
    /** Internal, not API. */ public ChatHistory history() { return history; }
    /** Internal, not API. */ public ChatHud hud() { return hud; }
    /** Internal, not API. */ public SpeechBubbles bubbles() { return bubbles; }

    /** Internal, not API. */
    public void settingsChanged(Player player) {
        try { core.settings().changed(player); } catch (RuntimeException ignored) { }
    }
}
