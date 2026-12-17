package at.esoren.vystormchat.tabs;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.discord.DiscordBridge;
import at.esoren.vystormchat.discord.DiscordText;
import at.esoren.vystormchat.history.ChatHistory;
import at.esoren.vystormchat.history.ChatHud;
import at.esoren.vystormchat.integrations.ChatLookLink;
import at.esoren.vystormchat.messaging.PrivateMessages;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

/**
 * Warframe-like channel tabs in the vanilla chat (1.25.0, switch {@code chat-tabs.enabled}, on by default since 1.27.0): a clickable
 * tab line (All, every channel the player reads, Discord, one tab per private conversation). Clicking a tab selects it;
 * the selected tab decides where the next message goes (a private tab writes to that player) and, with the filter on,
 * which lines the chat shows. Tabs with unread lines blink (marker colours animated by Core's text shader when the
 * pack has the chat blink patch; otherwise they simply stay gold or orange), mentions and private messages stronger.
 * The tab line is sent on join, on every tab change and when a new private tab opens, and again only when it scrolled
 * away and something changed, or a tab started to blink, at most every {@code refresh-min-seconds}.
 * Server thread only for Bukkit operations. Snapshot reads may run on any thread.
 * Internal, not API.
 */
public final class ChatTabs {
    /** Marker colours the chat blink shader animates (red 247, exact green/blue); plain clients see gold / orange. */
    static final TextColor BLINK_UNREAD = TextColor.color(0xF7, 0xC8, 0x01), BLINK_MENTION = TextColor.color(0xF7, 0x50, 0x02);
    static final String COMMAND = "/vchat tab ";
    /** Command key that opens and selects the private tab of a player: {@code w.NAME}. */
    static final String WRITE_PREFIX = "w.";

    /** One tab as drawn: key, label, icon, colour, state, unread count, whether it has a close button, hover text. Internal, not API. */
    public record Tab(String key, String label, String icon, TextColor colour, TabBook.Mark mark, int unread, boolean closable, Component hover) {}

    private final ChatPlugin plugin;
    private final Map<UUID, TabBook> books = new ConcurrentHashMap<>();

    /** Internal, not API. */
    public boolean filter = true, alwaysShowPrivate = true, lineIcons = true, lineActions = true, blink = true;
    int replay = 8, pmTabs = 3, refreshLines = 8, joinDelayTicks = 60;
    long refreshMillis = 20_000;
    String allWritesTo = "";
    Map<String, String> icons = Map.of();

    /** Internal, not API. */
    public ChatTabs(ChatPlugin plugin) { this.plugin = plugin; }

    /** Internal, not API. */
    public void configure(ConfigurationSection section) {
        filter = section == null || section.getBoolean("filter", true);
        alwaysShowPrivate = section == null || section.getBoolean("always-show-private", true);
        lineIcons = section == null || section.getBoolean("line-icons", true);
        lineActions = section == null || section.getBoolean("line-actions", true);
        blink = section == null || section.getBoolean("blink", true);
        replay = section == null ? 8 : Math.clamp(section.getInt("replay-lines", 8), 0, 30);
        pmTabs = section == null ? 3 : Math.clamp(section.getInt("private-tabs", 3), 1, 8);
        refreshLines = section == null ? 8 : Math.clamp(section.getInt("refresh-after-lines", 8), 1, 100);
        refreshMillis = (section == null ? 20 : Math.clamp(section.getInt("refresh-min-seconds", 20), 5, 600)) * 1000L;
        allWritesTo = section == null ? "" : section.getString("all-writes-to", "").trim().toLowerCase(Locale.ROOT);
        icons = parseIcons(section == null ? null : section.getConfigurationSection("icons"));
        for (TabBook book : books.values()) synchronized (book) { book.touch(); }
    }

    static Map<String, String> parseIcons(ConfigurationSection section) {
        Map<String, String> out = new HashMap<>();
        if (section != null) for (String key : section.getKeys(false)) {
            String value = section.getString(key, "");
            if (value != null && !value.isBlank() && value.codePointCount(0, value.length()) <= 2)
                out.put(key.toLowerCase(Locale.ROOT), value.strip());
        }
        return Map.copyOf(out);
    }

    /** Internal, not API. */
    public boolean active() {
        ChatService service = plugin.service();
        return service != null && service.settings() != null && service.settings().active(Settings.Feature.CHAT_TABS);
    }

    /** Line decorations (icons, click to switch / copy) are on. Internal, not API. */
    public boolean decorates() { return active() && (lineIcons || lineActions); }

    TabBook book(UUID player) { return books.computeIfAbsent(player, id -> new TabBook()); }

    TabBook existing(UUID player) { return books.get(player); }

    /** Internal, not API. */
    public void forget(UUID player) { books.remove(player); }

    // ------------------------------------------------------------------ icons and keys

    /** Default icon per scope or channel id; {@code chat-tabs.icons.<id>} overrides. Symbols the vanilla font has. */
    static String defaultIcon(Channel channel) {
        return switch (channel.id()) {
            case "trade" -> "⚖";
            case "staff" -> "⚒";
            default -> switch (channel.scope()) {
                case GLOBAL -> "✦";
                case WORLD -> "☀";
                case LOCAL -> "☘";
                case REGION -> "⌂";
                case PARTY -> "⚔";
                case CITY -> "♜";
                case FACTION -> "⚑";
                case NETWORK -> "☁";
            };
        };
    }

    String icon(Channel channel) { return icons.getOrDefault(channel.id(), defaultIcon(channel)); }

    String allIcon() { return icons.getOrDefault(TabBook.ALL, "≡"); }

    String discordIcon() { return icons.getOrDefault(TabBook.DISCORD, "✆"); }

    /** Internal, not API. */
    public String pmIcon() { return icons.getOrDefault("private", "✉"); }

    /** The tabs a channel line belongs to: its channel and Discord when the channel is bridged. Internal, not API. */
    public Set<String> keys(Channel channel) {
        Set<String> keys = new LinkedHashSet<>();
        keys.add(TabBook.channelKey(channel.id()));
        Channel discord = discordChannel();
        if (discord != null && discord.id().equals(channel.id())) keys.add(TabBook.DISCORD);
        return keys;
    }

    /** The channel the Discord tab writes to: the first channel bridged to Discord, or null. Internal, not API. */
    public Channel discordChannel() {
        DiscordBridge bridge = plugin.discord();
        ChatService service = plugin.service();
        if (bridge == null || service == null) return null;
        for (Channel channel : service.settings().channels.values()) if (bridge.outbound(channel)) return channel;
        return null;
    }

    Channel allChannel() {
        Settings settings = plugin.service().settings();
        Channel chosen = allWritesTo.isEmpty() ? null : settings.channel(allWritesTo);
        return chosen != null ? chosen : settings.defaultChannel();
    }

    // ------------------------------------------------------------------ filter and bookkeeping

    /** Whether the viewer's selected tab hides this line from the chat (read-only; any thread). Internal, not API. */
    public boolean hides(UUID viewer, Set<String> keys, boolean pm, boolean mention) {
        if (!active() || !filter) return false;
        TabBook book = books.get(viewer);
        if (book == null) return false;
        synchronized (book) { return !book.visible(keys, pm, mention, false, true, alwaysShowPrivate); }
    }

    /** Books a line that reached the viewer (shown or hidden). Any thread. Internal, not API. */
    public void arrived(UUID viewer, Set<String> keys, boolean pm, boolean mention, boolean own) {
        if (!active()) return;
        TabBook book = book(viewer);
        synchronized (book) { book.arrive(keys, pm, mention, own, filter, alwaysShowPrivate, 999); }
    }

    // ------------------------------------------------------------------ the tab list

    /** Internal, not API. */
    public List<Tab> tabs(Player player) {
        TabBook book = book(player.getUniqueId());
        var lang = plugin.lang();
        String language = lang.language(player);
        List<Tab> out = new ArrayList<>();
        synchronized (book) {
            Channel all = allChannel();
            out.add(new Tab(TabBook.ALL, lang.plain(language, "tabs.all"), allIcon(), NamedTextColor.WHITE, book.mark(TabBook.ALL), 0, false,
                    lang.component(language, "tabs.hover-all", "channel", all == null ? "-" : all.label(lang, language))));
            for (Channel channel : ChatHud.channels(plugin, player)) {
                if (channel.scope() == Channel.Scope.NETWORK && (plugin.network() == null || !plugin.network().available())) continue;
                String key = TabBook.channelKey(channel.id());
                String label = channel.label(lang, language);
                out.add(new Tab(key, label, icon(channel), TabLine.colour(channel.color()), book.mark(key), book.unread(key), false,
                        hover(language, label, book.unread(key), channel.writable(player::hasPermission))));
            }
            Channel discord = discordChannel();
            if (discord != null && discord.readable(player::hasPermission)) {
                String label = lang.plain(language, "tabs.discord");
                out.add(new Tab(TabBook.DISCORD, label, discordIcon(), TextColor.color(0x7289DA), book.mark(TabBook.DISCORD), book.unread(TabBook.DISCORD), false,
                        hover(language, label, book.unread(TabBook.DISCORD), discord.writable(player::hasPermission))));
            }
            for (String name : book.pmNames()) {
                String key = TabBook.pmKey(name);
                int unread = book.unread(key);
                Component hover = lang.component(language, "tabs.hover-private", "player", name);
                if (unread > 0) hover = hover.appendNewline().append(lang.component(language, "tabs.hover-unread", "count", unread));
                // long names are cut, so the tab line stays on one chat line more often
                out.add(new Tab(key, DiscordText.cut(name, 9), pmIcon(), TextColor.color(0xFF77CC), book.mark(key), unread, true, hover));
            }
        }
        return out;
    }

    private Component hover(String language, String label, int unread, boolean writable) {
        var lang = plugin.lang();
        Component hover = lang.component(language, writable ? "tabs.hover-channel" : "tabs.hover-read-only", "tab", label);
        if (unread > 0) hover = hover.appendNewline().append(lang.component(language, "tabs.hover-unread", "count", unread));
        return hover;
    }

    Component line(Player player) {
        Component close = plugin.lang().component(player, "tabs.hover-close");
        ChatLookLink look = plugin.look();
        if (look != null && look.shows(player)) {
            Component chips = TabLine.chipLine(tabs(player), close, blink, look);
            if (chips != null) return chips;
        }
        return TabLine.line(tabs(player), close, blink);
    }

    /** Internal, not API. */
    public void sendLine(Player player) {
        if (!active() || !player.isOnline()) return;
        plugin.core().compat().platform().sendMessage(player, line(player));
        ChatLookLink look = plugin.look();
        boolean chips = look != null && look.shows(player);
        TabBook book = book(player.getUniqueId());
        synchronized (book) { book.lineSent(System.currentTimeMillis()); book.lineLook(chips); }
    }

    /**
     * Core's chat look changed for the player (pack loaded, personal setting switched): the tab line is sent again when
     * the last one was drawn the other way. Nothing before the first line (the join line comes anyway). Server thread.
     * Internal, not API.
     */
    public void lookChanged(Player player) {
        if (!active() || !player.isOnline()) return;
        ChatLookLink look = plugin.look();
        boolean chips = look != null && look.shows(player);
        TabBook book = book(player.getUniqueId());
        Boolean last;
        synchronized (book) { last = book.lineLook(); }
        if (last != null && last != chips) sendLine(player);
    }

    // ------------------------------------------------------------------ selecting

    /** {@code /vchat tab KEY}: selects (or closes, {@code x.NAME}) a tab. Server thread. Internal, not API. */
    public void select(Player player, String rawKey) {
        if (plugin.refuse(player, Settings.Feature.CHAT_TABS)) return;
        String key = rawKey.toLowerCase(Locale.ROOT);
        TabBook book = book(player.getUniqueId());
        if (key.startsWith(TabBook.CLOSE_PREFIX)) {
            boolean closed;
            synchronized (book) { closed = book.closePm(TabBook.PM_PREFIX + key.substring(TabBook.CLOSE_PREFIX.length())); }
            if (closed && TabBook.ALL.equals(selected(player))) focusQuiet(player, allChannel());
            sendLine(player);
            plugin.tabsChanged(player);
            return;
        }
        if (key.startsWith(WRITE_PREFIX)) {
            // "w.NAME": open (or reuse) the private tab of NAME and select it (click on a name or "Reply")
            Player target = PrivateMessages.find(player, rawKey.substring(WRITE_PREFIX.length()));
            if (target == null || target.equals(player)) {
                plugin.lang().send(player, "tabs.private-offline", "player", rawKey.substring(WRITE_PREFIX.length()));
                return;
            }
            synchronized (book) { book.openPm(target.getName(), pmTabs); }
            key = TabBook.pmKey(target.getName());
        }
        Tab tab = null;
        for (Tab candidate : tabs(player)) if (candidate.key().equals(key)) tab = candidate;
        if (tab == null) {
            plugin.lang().send(player, "tabs.unknown");
            sendLine(player);
            return;
        }
        if (TabBook.isPm(key)) {
            String name;
            synchronized (book) { name = book.pmName(key); }
            if (name == null || PrivateMessages.find(player, name) == null) {
                plugin.lang().send(player, "tabs.private-offline", "player", name == null ? key : name);
                return;
            }
        } else {
            Channel channel = switch (key) {
                case TabBook.ALL -> allChannel();
                case TabBook.DISCORD -> discordChannel();
                default -> plugin.service().settings().channel(key.substring(TabBook.CHANNEL_PREFIX.length()));
            };
            // "All" may show channels the player cannot write in; only a channel tab must accept the focus
            if (channel == null || !focusQuiet(player, channel) && !TabBook.ALL.equals(key)) return;
        }
        synchronized (book) { book.select(key); }
        showSelection(player, tab);
        plugin.tabsChanged(player);
    }

    /** The player chose a channel elsewhere (/ch, menu, alias): its tab becomes the selected one. Server thread. Internal, not API. */
    public void followFocus(Player player, Channel channel) {
        String key = TabBook.channelKey(channel.id());
        TabBook book = book(player.getUniqueId());
        synchronized (book) {
            if (book.selected().equals(key)) return;
            book.select(key);
        }
        plugin.tasks().entityLater(player, 1L, () -> sendLine(player));
        plugin.tabsChanged(player);
    }

    String selected(Player player) {
        TabBook book = book(player.getUniqueId());
        synchronized (book) { return book.selected(); }
    }

    private boolean focusQuiet(Player player, Channel channel) {
        return channel != null && plugin.focus(player, channel, false);
    }

    /** Header, the tab's last lines from the history (the "filtered" chat) and the tab line. */
    private void showSelection(Player player, Tab tab) {
        var platform = plugin.core().compat().platform();
        var lang = plugin.lang();
        platform.sendMessage(player, lang.component(player, "tabs.header", "tab", tab.icon() + " " + tab.label()));
        List<ChatHistory.Entry> lines = replay > 0 && plugin.history() != null ? replayLines(player.getUniqueId(), tab.key()) : List.of();
        if (lines.isEmpty()) platform.sendMessage(player, lang.component(player, "tabs.empty"));
        for (int i = lines.size() - 1; i >= 0; i--) platform.sendMessage(player, replayLine(player, lines.get(i)));
        sendLine(player);
    }

    List<ChatHistory.Entry> replayLines(UUID viewer, String key) {
        List<ChatHistory.Entry> out = new ArrayList<>();
        Channel discord = TabBook.DISCORD.equals(key) ? discordChannel() : null;
        for (ChatHistory.Entry entry : plugin.history().recent(viewer, plugin.history().size())) {
            if (out.size() >= replay) break;
            if (matches(key, entry, discord)) out.add(entry);
        }
        return out;
    }

    static boolean matches(String key, ChatHistory.Entry entry, Channel discord) {
        if (TabBook.ALL.equals(key)) return true;
        if (TabBook.isPm(key)) return entry.pm() && TabBook.pmKey(entry.name()).equals(key);
        if (TabBook.DISCORD.equals(key)) return discord != null && entry.channel().equals(discord.id());
        return TabBook.isChannel(key) && entry.channel().equals(key.substring(TabBook.CHANNEL_PREFIX.length()));
    }

    private Component replayLine(Player player, ChatHistory.Entry entry) {
        Settings settings = plugin.service().settings();
        Channel channel = entry.pm() ? null : settings.channel(entry.channel());
        String icon = entry.pm() ? pmIcon() : channel == null ? "•" : icon(channel);
        TextColor colour = entry.pm() ? TextColor.color(0xFF77CC) : channel == null ? NamedTextColor.GRAY : TabLine.colour(channel.color());
        String name = entry.pm() && entry.own() ? "→ " + entry.name() : entry.name();
        Component line = Component.text().append(Component.text("↺ ", NamedTextColor.DARK_GRAY)).append(Component.text(icon + " ", colour))
                .append(Component.text(name + ": ", NamedTextColor.GRAY)).append(Component.text(entry.text(), NamedTextColor.GRAY)).build();
        ChatLookLink look = plugin.look();
        return look == null ? line : look.withBar(player, colour, line);
    }

    // ------------------------------------------------------------------ line decorations

    /** The channel icon in the channel colour; clicking it selects the channel tab. Internal, not API. */
    public Component icon(String language, Channel channel) {
        String label = channel.label(plugin.lang(), language);
        return Component.text(icon(channel) + " ", TabLine.colour(channel.color()))
                .clickEvent(ClickEvent.runCommand(COMMAND + TabBook.channelKey(channel.id())))
                .hoverEvent(HoverEvent.showText(plugin.lang().component(language, "tabs.line-switch", "tab", label)));
    }

    /** A channel line from outside the normal pipeline (network, Discord): icon in front when line icons are on. Internal, not API. */
    public Component decorateChannelLine(Player viewer, Channel channel, Component line) {
        if (lineIcons) line = Component.text().append(icon(plugin.lang().language(viewer), channel)).append(line).build();
        ChatLookLink look = plugin.look();
        return look == null ? line : look.withBar(viewer, TabLine.colour(channel.color()), line);
    }

    /** The message text: click copies it, the hover names the actions of the line. Internal, not API. */
    public Component copyable(String language, Component body, String plain) {
        if (!lineActions) return body;
        return Component.text().append(body).clickEvent(ClickEvent.copyToClipboard(plain))
                .hoverEvent(HoverEvent.showText(plugin.lang().component(language, "tabs.line-copy"))).build();
    }

    /** Click on a name: open the private tab of that player and write there. Internal, not API. */
    public static ClickEvent writeTo(String name) { return ClickEvent.runCommand(COMMAND + WRITE_PREFIX + name); }

    // ------------------------------------------------------------------ routing

    /**
     * A private tab is selected and the text has no channel quick prefix: the text goes to that player as a private
     * message (server thread) and true is returned, so the chat event is cancelled. Any thread.
     * Internal, not API.
     */
    public boolean routePrivate(Player player, String raw) {
        if (!active()) return false;
        TabBook book = books.get(player.getUniqueId());
        if (book == null) return false;
        String name;
        synchronized (book) {
            if (!TabBook.isPm(book.selected())) return false;
            name = book.pmName(book.selected());
        }
        Settings settings = plugin.service().settings();
        String text = privateText(name, settings.channels.values(), settings.enabled(Settings.Feature.QUICK_PREFIXES), raw);
        if (text == null) return false;
        plugin.tasks().entity(player, () -> { if (player.isOnline()) plugin.messages().send(player, name, text); });
        return true;
    }

    /**
     * Where the next message goes while a private tab ({@code pmName}) is selected: the text to send privately, or null
     * when it goes through the channels (no private tab, or the text starts with a channel's quick prefix). An escaped
     * prefix ("\!") stays a private message without the backslash. Pure.
     */
    static String privateText(String pmName, Iterable<Channel> channels, boolean quickPrefixes, String raw) {
        if (pmName == null || raw == null) return null;
        if (!quickPrefixes) return raw;
        String literal = Channel.literal(channels, raw);
        if (literal.equals(raw) && Channel.quickPrefix(channels, raw) != null) return null;
        return literal;
    }

    /** After a private message: both sides get (or keep) the conversation tab; a new tab is announced with the tab line. Internal, not API. */
    public void privateMessage(CommandSender from, CommandSender to) {
        if (!active()) return;
        if (from instanceof Player sender) {
            TabBook book = book(sender.getUniqueId());
            synchronized (book) { book.openPm(to.getName(), pmTabs); book.arrive(Set.of(TabBook.pmKey(to.getName())), true, false, true, filter, alwaysShowPrivate, 999); }
            plugin.tabsChanged(sender);
        }
        if (to instanceof Player receiver) {
            TabBook book = book(receiver.getUniqueId());
            boolean fresh;
            synchronized (book) {
                fresh = book.openPm(from.getName(), pmTabs);
                book.arrive(Set.of(TabBook.pmKey(from.getName())), true, false, false, filter, alwaysShowPrivate, 999);
            }
            if (fresh) plugin.tasks().entityLater(receiver, 1L, () -> sendLine(receiver));
            plugin.tabsChanged(receiver);
        }
    }

    // ------------------------------------------------------------------ timing

    /** Internal, not API. */
    public void join(Player player) {
        if (!active()) return;
        book(player.getUniqueId());
        plugin.tasks().entityLater(player, joinDelayTicks, () -> sendLine(player));
    }

    /** Every second: re-sends the tab line where it is due. Internal, not API. */
    public void tick() {
        if (!active()) return;
        long now = System.currentTimeMillis();
        plugin.tasks().eachPlayer(player -> {
            TabBook book = books.get(player.getUniqueId());
            if (book == null) return;
            boolean due;
            synchronized (book) { due = book.due(now, refreshLines, refreshMillis); }
            if (due) sendLine(player);
        });
    }

    /** Whether the dock should keep showing the tile (something blinks). Internal, not API. */
    public boolean blinking(UUID player) {
        TabBook book = books.get(player);
        if (book == null || !active()) return false;
        synchronized (book) { return book.unreadTotal() > 0; }
    }
}
