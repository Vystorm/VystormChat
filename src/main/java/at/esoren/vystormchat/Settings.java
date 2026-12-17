package at.esoren.vystormchat;

import at.esoren.vystormchat.alerts.KeywordAlerts;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.discord.DiscordConfig;
import at.esoren.vystormchat.format.Emojis;
import at.esoren.vystormchat.format.Formats;
import at.esoren.vystormchat.moderation.internal.SpamGuard;
import at.esoren.vystormchat.moderation.internal.WordFilter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

/** Everything read from {@code config.yml}; a reload builds a new instance, so readers always see one consistent set. Server thread only for Bukkit operations. Snapshot reads may run on any thread. Internal, not API. */
public final class Settings {
    /** Internal, not API. */
    public enum FilterAction { CENSOR, BLOCK }

    /**
     * Every feature with its on/off key in config.yml (on by default except the Discord bridge; a missing key counts as
     * its default). Features with {@code needs} do nothing while one of those is off ({@link #active}). The description
     * in {@code /vadmin features} is the language key {@code switches.<id>}. Keys that existed before 1.17.0 keep
     * their names. While {@link #CHAT} is off every other feature counts as off too.
     * Internal, not API.
     */
    public enum Feature {
        /** Master switch: Vystorm Chat leaves the server chat alone and its commands are switched off. */
        CHAT("chat.enabled"),
        QUICK_PREFIXES("quick-prefixes.enabled"),
        PAID_CHANNELS("paid-channels.enabled"),
        FREE_FALLBACK("paid-channels.free-without-economy"),
        CHANNEL_CHOICE("channel-choice.enabled"),
        NOBODY_HEARD("notify-nobody-heard"),
        FAMILY_LINKS("family-links.enabled"),
        CLIENT_TABS("client-tabs"),
        NAME_FORMATS("name-formats.enabled"),
        PLACEHOLDERAPI("placeholderapi"),
        HOVER_CARDS("hover-cards.enabled"),
        TIMESTAMPS("timestamps.enabled"),
        SHOWCASE("showcase.enabled"),
        EMOJIS("emojis.enabled"),
        LINKS("links.enabled"),
        MENTIONS("mentions.enabled"),
        PLAIN_NAMES("mentions.plain-names", false),
        MENTION_ACTION_BAR("mentions.action-bar"),
        PLAYER_FORMATTING("player-formatting.enabled"),
        KEYWORDS("keyword-alerts.enabled"),
        PRIVATE_MESSAGES("private-messages.enabled"),
        IGNORE("ignore.enabled"),
        SOCIAL_SPY("social-spy.enabled"),
        SPAM("moderation.spam.enabled"),
        FILTER("moderation.filter.enabled"),
        NOTIFY_STAFF("moderation.notify-staff"),
        MUTES("mutes.enabled"),
        CLEAR_CHAT("clear-chat.enabled"),
        SLOW_MODE("slow-mode.enabled"),
        REPORTS("reports.enabled"),
        LOG("log.enabled"),
        PM_LOG("log.private-messages", false, LOG),
        CONSOLE_LOG("console-log"),
        ANNOUNCEMENTS("announcements.enabled"),
        BUBBLES("bubbles.enabled"),
        CHAT_MENU("chat-menu.enabled"),
        RELAY("relay.enabled"),
        /** The ranking chat:messages in Core's placeholders (1.19.0; needs Core 0.67.0). Off: nothing is counted or offered. */
        RANKINGS("rankings.enabled"),
        TUTORIAL("tutorial.enabled"),
        /** Console warning at start (and once while running) when another plugin formats or re-sends chat too. */
        COMPATIBILITY_CHECK("compatibility-check.enabled"),
        // Chat HUD and history screen (1.24.0): on by default since 1.27.0; a missing key counts as on
        /** The newest chat lines and channel tabs with unread counts in Core's HUD corner window. */
        CHAT_HUD("chat-hud.enabled"),
        /** The history screen with every channel's last lines, unread counts and a private messages tab (/vchat ui). */
        CHAT_HISTORY("chat-history.enabled"),
        // Chat tabs (1.25.0, on by default since 1.27.0) and network chat (off): a missing key counts as the default
        /** Clickable channel tabs in the chat (All, channels, Discord, private conversations) that choose where you write. */
        CHAT_TABS("chat-tabs.enabled"),
        /** Vystorm look for the chat (1.26.0, Core 0.83.0 and its pack): panel box, channel colour bars, tab chips. On by default. */
        CHAT_LOOK("chat-look.enabled"),
        /** Channels with scope network are relayed to the other servers through Vystorm Core's network hub. */
        NETWORK_CHAT("network-chat.enabled", false),
        // Tab list (1.23.0, on by default since 1.27.0): a missing key counts as on for the module, off for its network part
        /** The player list: header and footer, names with prefix and suffix, order and sections. */
        TABLIST("tablist.enabled"),
        TABLIST_HEADER("tablist.header.enabled", true, TABLIST),
        TABLIST_NAMES("tablist.names.enabled", true, TABLIST),
        /** Players of the other servers of the network as entries in the player list (needs Vystorm Core 0.53.0 and a proxy hub). */
        TABLIST_NETWORK("tablist.network.enabled", false, TABLIST),
        TABLIST_SECTIONS("tablist.sections.enabled", true, TABLIST),
        // Discord bridge (1.18.0): off by default, a missing key counts as off
        /** Level 1: chat channels with a webhook post to Discord. Every other Discord switch needs this one. */
        DISCORD("discord.enabled", false),
        DISCORD_USER_MENTIONS("discord.user-mentions.enabled", false, DISCORD),
        DISCORD_JOIN("discord.events.join.enabled", false, DISCORD),
        DISCORD_LEAVE("discord.events.leave.enabled", false, DISCORD),
        DISCORD_FIRST_JOIN("discord.events.first-join.enabled", false, DISCORD),
        DISCORD_DEATH("discord.events.death.enabled", false, DISCORD),
        DISCORD_ADVANCEMENT("discord.events.advancement.enabled", false, DISCORD),
        DISCORD_SERVER_START("discord.events.server-start.enabled", false, DISCORD),
        DISCORD_SERVER_STOP("discord.events.server-stop.enabled", false, DISCORD),
        /** Level 2: the bot connects to the Discord gateway; Discord messages show in Minecraft. */
        DISCORD_BOT("discord.bot.enabled", false, DISCORD),
        DISCORD_PLAYER_COUNT("discord.bot.player-count.enabled", false, DISCORD_BOT),
        DISCORD_INVITE("discord.invite.enabled", false, DISCORD),
        DISCORD_REPORTS("discord.reports.enabled", false, DISCORD, REPORTS);

        /** Internal, not API. */
        public final String path;
        /** The value of a missing key. Internal, not API. */
        public final boolean defaultOn;
        /** Switches this one needs; while one of them is off this one does nothing. */
        final List<Feature> needs;

        Feature(String path) { this(path, true); }

        Feature(String path, boolean defaultOn, Feature... needs) {
            this.path = path;
            this.defaultOn = defaultOn;
            this.needs = List.of(needs);
        }

        /** Language key of the one-line description. Internal, not API. */
        public String description() { return "switches." + name().toLowerCase(Locale.ROOT).replace('_', '-'); }

        /** Language key of the readable name shown in {@code /vadmin features}. Internal, not API. */
        public String label() { return "switch-names." + name().toLowerCase(Locale.ROOT).replace('_', '-'); }

        /** Internal, not API. */
        public boolean needsRestart() { return this == TUTORIAL; }
    }

    /** Switched-off features as written in config.yml (without the master rule). */
    final Set<Feature> off;

    /** Internal, not API. */
    public final Map<String, Channel> channels;
    /** Internal, not API. */
    public final String defaultChannel;
    /** Internal, not API. */
    public final Formats formats;
    /** Internal, not API. */
    public final List<String> hoverCard;
    /** Internal, not API. */
    public final String timestampFormat;
    /** Internal, not API. */
    public final boolean notifyNobodyHeard, consoleLog, placeholderApi, clientTabs;
    /** Internal, not API. */
    public final int maxLength;

    /** Internal, not API. */
    public final boolean mentionsEnabled, mentionsPlainNames, mentionActionBar;
    /** Internal, not API. */
    public final String mentionHighlight, mentionHighlightSelf, mentionSound;
    /** Internal, not API. */
    public final float mentionVolume, mentionPitch;
    /** Internal, not API. */
    public final long mentionCooldownMillis;

    /** Internal, not API. */
    public final boolean showcaseEnabled;
    /** Internal, not API. */
    public final boolean emojisEnabled;
    /** Internal, not API. */
    public final Map<String, String> emojis;
    /** Internal, not API. */
    public final Set<String> itemTokens, inventoryTokens, positionTokens;

    /** Internal, not API. */
    public final String linkFormat;
    /** Internal, not API. */
    public final FilterAction linkAction;
    /** Internal, not API. */
    public final Set<String> allowedDomains;
    /** Internal, not API. */
    public final String linkReplacement;

    /** Internal, not API. */
    public final SpamGuard.Settings spam;
    /** Internal, not API. */
    public final WordFilter filter;
    /** Internal, not API. */
    public final FilterAction filterAction;
    /** Internal, not API. */
    public final boolean notifyStaffOnBlock;
    /** Internal, not API. */
    public final Set<String> mutedCommands;
    /** Internal, not API. */
    public final int clearLines;

    /** Internal, not API. */
    public final boolean reportsEnabled, privateMessagesEnabled, ignoreEnabled, mutesEnabled;

    /** Internal, not API. */
    public final String pmTo, pmFrom, pmSpy, pmSound;
    /** Internal, not API. */
    public final float pmVolume, pmPitch;

    /** Internal, not API. */
    public final boolean logEnabled;
    /** Internal, not API. */
    public final double logMaxMegabytes;
    /** Internal, not API. */
    public final int logKeepDays;

    /** Internal, not API. */
    public final boolean regionLookup;
    /** Internal, not API. */
    public final boolean keywordsEnabled;
    /** Internal, not API. */
    public final int keywordLimit;
    /** Internal, not API. */
    public final long keywordCooldownMillis;

    /** Lower-case PlaceholderAPI tokens without %, whose results keep their colours and tags. */
    final Set<String> trustedPlaceholders;
    /** Channel ids whose chat stays in the server chat for other plugins; "*" = all. */
    final Set<String> relayChannels;

    /** Internal, not API. */
    public Settings(FileConfiguration config, Logger log) {
        Set<Feature> switchedOff = java.util.EnumSet.noneOf(Feature.class);
        for (Feature feature : Feature.values()) if (!config.getBoolean(feature.path, feature.defaultOn)) switchedOff.add(feature);
        off = java.util.Collections.unmodifiableSet(switchedOff);
        channels = Channel.parseAll(config.getConfigurationSection("channels"), log);
        if (channels.isEmpty()) {
            log.warning("No valid channel in config.yml; using a plain global channel");
            channels.put("global", new Channel("global", "Global", "<gray>[G]</gray>", "white", Channel.Scope.GLOBAL,
                    "<channel> <name> <dark_gray>»</dark_gray> <message>", "", List.of(), "", "", 0, 0, true, true, false,
                    Set.of(), 100, Set.of(), "global", "", "OAK_SIGN", false));
        }
        // network chat on but no channel with scope network: a built-in "network" channel (1.25.0), so one switch is enough
        if (!off.contains(Feature.NETWORK_CHAT) && channels.values().stream().noneMatch(c -> c.scope() == Channel.Scope.NETWORK)
                && !channels.containsKey("network"))
            channels.put("network", new Channel("network", "Network", "<dark_aqua>[<channel_name>]</dark_aqua>", "#d8f4ff", Channel.Scope.NETWORK,
                    "<channel> <name><dark_gray>:</dark_gray> <message>", "", List.of(), "", "", 0, 0, true, true, false,
                    Set.of(), 100, Set.of(), "global", "", "ENDER_EYE", false));
        String wanted = config.getString("default-channel", "global").toLowerCase(Locale.ROOT);
        if (!channels.containsKey(wanted)) {
            String first = channels.keySet().iterator().next();
            log.warning("default-channel '" + wanted + "' does not exist; using '" + first + "'");
            wanted = first;
        }
        defaultChannel = wanted;
        formats = Formats.parse(config.getConfigurationSection("name-formats"));
        hoverCard = lower(config.getStringList("hover-card"));
        String pattern = config.getString("timestamp-format", "HH:mm:ss");
        try {
            java.time.format.DateTimeFormatter.ofPattern(pattern);
        } catch (IllegalArgumentException invalid) {
            log.warning("timestamp-format '" + pattern + "' is no valid time pattern; using HH:mm:ss");
            pattern = "HH:mm:ss";
        }
        timestampFormat = pattern;
        notifyNobodyHeard = enabled(Feature.NOBODY_HEARD);
        consoleLog = enabled(Feature.CONSOLE_LOG);
        placeholderApi = enabled(Feature.PLACEHOLDERAPI);
        trustedPlaceholders = new HashSet<>();
        for (String token : config.getStringList("placeholderapi-trusted")) trustedPlaceholders.add(placeholderKey(token));
        relayChannels = new HashSet<>(config.isList("relay.only-channels") ? lower(config.getStringList("relay.only-channels")) : List.of("global"));
        clientTabs = enabled(Feature.CLIENT_TABS);
        maxLength = Math.clamp(config.getInt("max-message-length", 256), 16, 256);

        mentionsEnabled = enabled(Feature.MENTIONS);
        mentionsPlainNames = enabled(Feature.PLAIN_NAMES);
        mentionActionBar = enabled(Feature.MENTION_ACTION_BAR);
        mentionHighlight = config.getString("mentions.highlight", "<aqua><mention></aqua>");
        mentionHighlightSelf = config.getString("mentions.highlight-self", "<yellow><bold><mention></bold></yellow>");
        mentionSound = config.getString("mentions.sound", "entity.experience_orb.pickup");
        mentionVolume = (float) config.getDouble("mentions.volume", 0.8);
        mentionPitch = (float) config.getDouble("mentions.pitch", 1.4);
        mentionCooldownMillis = Math.max(0, config.getInt("mentions.cooldown-seconds", 3)) * 1000L;

        showcaseEnabled = enabled(Feature.SHOWCASE);
        emojisEnabled = enabled(Feature.EMOJIS);
        emojis = Emojis.read(config.getConfigurationSection("emojis.codes"));
        itemTokens = tokens(config.getStringList("showcase.item"), List.of("[item]", "[i]"));
        inventoryTokens = tokens(config.getStringList("showcase.inventory"), List.of("[inv]", "[inventory]"));
        positionTokens = tokens(config.getStringList("showcase.position"), List.of("[pos]", "[loc]"));

        linkFormat = config.getString("links.format", "<aqua><underlined><link></underlined></aqua>");
        linkAction = action(config.getString("links.without-permission", "censor"));
        allowedDomains = new HashSet<>(lower(config.getStringList("links.allowed-domains")));
        linkReplacement = config.getString("links.replacement", "[link removed]");

        ConfigurationSection spamSection = config.getConfigurationSection("moderation.spam");
        spam = spamSection == null ? SpamGuard.Settings.OFF : new SpamGuard.Settings(
                spamSection.getBoolean("enabled", true) && enabled(Feature.CHAT),
                Math.max(0, spamSection.getInt("repeat-seconds", 30)) * 1000L,
                Math.max(0, spamSection.getInt("flood-messages", 4)),
                Math.max(0, spamSection.getInt("flood-seconds", 5)) * 1000L,
                Math.max(1, spamSection.getInt("caps-min-letters", 8)),
                Math.clamp(spamSection.getInt("caps-max-percent", 70), 1, 100),
                "block".equalsIgnoreCase(spamSection.getString("caps-action", "lowercase")),
                Math.max(0, spamSection.getInt("max-repeated-characters", 4)));
        boolean filterOn = enabled(Feature.FILTER);
        var words = new java.util.ArrayList<>(config.getStringList("moderation.filter.words"));
        for (String code : config.getStringList("moderation.filter.languages"))
            if (code.matches("[a-z_]+")) words.addAll(config.getStringList("moderation.filter.lists." + code));
        filter = filterOn ? WordFilter.of(words, config.getStringList("moderation.filter.regex"),
                config.getString("moderation.filter.replacement", "*"), log) : WordFilter.NONE;
        filterAction = action(config.getString("moderation.filter.action", "censor"));
        notifyStaffOnBlock = enabled(Feature.NOTIFY_STAFF);
        mutedCommands = new HashSet<>();
        for (String command : config.getStringList("moderation.muted-commands")) mutedCommands.add(command.toLowerCase(Locale.ROOT).replaceFirst("^/", "").trim());
        clearLines = Math.clamp(config.getInt("moderation.clear-lines", 100), 10, 300);

        reportsEnabled = enabled(Feature.REPORTS);
        privateMessagesEnabled = enabled(Feature.PRIVATE_MESSAGES);
        ignoreEnabled = enabled(Feature.IGNORE);
        mutesEnabled = enabled(Feature.MUTES);

        pmTo = config.getString("private-messages.format-to", "<gray>[<white>me</white> <dark_gray>→</dark_gray> <name>]</gray> <white><message>");
        pmFrom = config.getString("private-messages.format-from", "<gray>[<name> <dark_gray>→</dark_gray> <white>me</white>]</gray> <white><message>");
        pmSpy = config.getString("private-messages.format-spy", "<dark_gray>[Spy] <gray><sender> → <receiver>:</gray> <message>");
        pmSound = config.getString("private-messages.sound", "block.note_block.pling");
        pmVolume = (float) config.getDouble("private-messages.volume", 0.6);
        pmPitch = (float) config.getDouble("private-messages.pitch", 1.6);

        keywordsEnabled = enabled(Feature.KEYWORDS);
        keywordLimit = Math.clamp(config.getInt("keyword-alerts.max-keywords", 10), 1, KeywordAlerts.MAX_KEYWORDS);
        keywordCooldownMillis = Math.clamp(config.getInt("keyword-alerts.cooldown-seconds", 10), 0, 3600) * 1000L;

        logEnabled = enabled(Feature.LOG);
        logMaxMegabytes = Math.max(0.1, config.getDouble("log.max-file-mb", 10.0));
        logKeepDays = Math.max(0, config.getInt("log.keep-days", 30));

        regionLookup = channels.values().stream().anyMatch(channel -> channel.scope() == Channel.Scope.REGION);
        discord = new DiscordConfig(config.getConfigurationSection("discord"), log, DiscordConfig.allowLocalForTests);
    }

    /** The Discord bridge's channels, webhooks and texts (the token is read by the bridge itself). Internal, not API. */
    public final DiscordConfig discord;

    /** Switched on and every switch it needs switched on too. Internal, not API. */
    public boolean active(Feature feature) {
        return enabled(feature) && missing(feature) == null;
    }

    /** The first switch {@code feature} needs that is off (deepest first), or null. Internal, not API. */
    public Feature missing(Feature feature) {
        for (Feature need : feature.needs) {
            Feature deeper = missing(need);
            if (deeper != null) return deeper;
            if (!enabled(need)) return need;
        }
        return null;
    }

    /** Add only the new section's missing leaves, preserving existing owner settings. Internal, not API. */
    public static boolean addKeywordDefaults(FileConfiguration config) {
        boolean changed = false;
        for (var entry : Map.<String, Object>of("enabled", true, "max-keywords", 10, "cooldown-seconds", 10).entrySet()) {
            String key = "keyword-alerts." + entry.getKey();
            if (!config.contains(key, true)) { config.set(key, entry.getValue()); changed = true; }
        }
        return changed;
    }

    private static FilterAction action(String text) {
        return "block".equalsIgnoreCase(text == null ? "" : text.trim()) ? FilterAction.BLOCK : FilterAction.CENSOR;
    }

    private static List<String> lower(List<String> values) {
        List<String> out = new ArrayList<>();
        for (String value : values) if (value != null && !value.isBlank()) out.add(value.trim().toLowerCase(Locale.ROOT));
        return out;
    }

    private static Set<String> tokens(List<String> configured, List<String> fallback) {
        List<String> list = lower(configured);
        return Set.copyOf(list.isEmpty() ? fallback : list);
    }

    /**
     * Channels whose forward command does not exist (e.g. partychat without Vystorm Parties) deliver their messages
     * themselves instead. Call before the settings are used.
     * Internal, not API.
     */
    public void dropMissingForwards(java.util.function.Predicate<String> commandExists, Logger log) {
        channels.replaceAll((id, channel) -> {
            if (channel.forwardCommand().isEmpty()) return channel;
            String command = channel.forwardCommand().split(" ", 2)[0];
            if (commandExists.test(command)) return channel;
            if (log != null) log.fine("Channel '" + id + "': /" + command + " does not exist (yet), messages are delivered by Vystorm Chat");
            return channel.withoutForward();
        });
    }

    /** Whether messages of this channel stay in the server chat, where other plugins (DiscordSRV ...) see them. Internal, not API. */
    public boolean relayed(Channel channel) {
        // relay.enabled off: no message stays in the server chat, so no other plugin sees any of them
        if (!enabled(Feature.RELAY)) return false;
        return relayChannels.contains("*") || relayChannels.contains(channel.id().toLowerCase(Locale.ROOT));
    }

    /** Whether a PlaceholderAPI token (with or without %) may keep its colours and tags. Internal, not API. */
    public boolean trustedPlaceholder(String token) { return trustedPlaceholders.contains(placeholderKey(token)); }

    /** Internal, not API. */
    public static String placeholderKey(String token) {
        String key = token == null ? "" : token.trim().toLowerCase(Locale.ROOT);
        if (key.startsWith("%")) key = key.substring(1);
        if (key.endsWith("%")) key = key.substring(0, key.length() - 1);
        return key;
    }

    /** Whether the feature is switched on in config.yml (every feature is off while chat.enabled is off). Internal, not API. */
    public boolean enabled(Feature feature) {
        return !off.contains(feature) && (feature == Feature.CHAT || !off.contains(Feature.CHAT));
    }

    /** Internal, not API. */
    public Channel channel(String id) { return id == null ? null : channels.get(id.toLowerCase(Locale.ROOT)); }

    /** A channel typed by a player: its id or one of its {@code aliases} (as in {@code /channel g}), any case; or null. Internal, not API. */
    public Channel find(String name) {
        Channel channel = channel(name);
        if (channel != null || name == null) return channel;
        String alias = name.toLowerCase(Locale.ROOT);
        for (Channel candidate : channels.values()) if (candidate.aliases().contains(alias)) return candidate;
        return null;
    }

    /** Internal, not API. */
    public Channel defaultChannel() { return channels.get(defaultChannel); }

    /** The channel {@code /vtrade} is bridged into, or null. Internal, not API. */
    public Channel coreTrade() {
        for (Channel channel : channels.values()) if (channel.coreTrade()) return channel;
        return null;
    }
}
