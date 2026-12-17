package at.esoren.vystormchat.network;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.chat.Delivery;
import at.esoren.vystormchat.discord.DiscordEvents;
import at.esoren.vystormchat.discord.DiscordText;
import at.esoren.vystormchat.format.Formats;
import at.esoren.vystormchat.moderation.internal.WordFilter;
import at.esoren.vystormchat.profile.Profile;
import at.esoren.vystormchat.tabs.ChatTabs;
import at.esoren.vystormchat.tabs.TabBook;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

/**
 * Network chat (1.25.0, switch {@code network-chat.enabled}, off by default): channels with {@code scope: network} are
 * heard on this server like global channels and relayed through Vystorm Core's network hub (Velocity, BungeeCord or
 * Waterfall with Core on the proxy) to every other server that has a channel with the same id and scope network. Only
 * the already checked plain text travels (mutes, filters and spam ran on the sending server); the receiving server
 * applies its own word filter again, its read permissions, worlds, channel choices and ignore lists. Without a
 * connected hub nothing is sent.
 * May be used on any thread.
 * Internal, not API.
 */
public final class ChatNetwork {
    static final String CHANNEL = "vystormchat:chat";
    /** Internal, not API. */
    public static final int VERSION = 1, MAX_TEXT = 512;

    /** One relayed line. Internal, not API. */
    public record Message(String channel, String server, UUID sender, String name, String text) {}

    /** The hub as far as the network chat needs it (Core's network or a test double). */
    interface Link {
        boolean connected();
        String serverName();
        void broadcast(String channel, byte[] payload);
        AutoCloseable subscribe(String channel, BiConsumer<String, byte[]> listener);
    }

    private final ChatPlugin plugin;
    private final Link link;
    private AutoCloseable subscription;
    private String format = "<channel> <dark_gray>[<server>]</dark_gray> <name><dark_gray>:</dark_gray> <message>";

    /** Internal, not API. */
    public ChatNetwork(ChatPlugin plugin, Link link) {
        this.plugin = plugin;
        this.link = link;
    }

    /** Internal, not API. */
    public void configure(ConfigurationSection section) {
        if (section != null) format = section.getString("format", format);
    }

    boolean active() {
        ChatService service = plugin.service();
        return service != null && service.settings() != null && service.settings().active(Settings.Feature.NETWORK_CHAT);
    }

    /** The switch is on and the hub is connected (the network tab shows only then). Internal, not API. */
    public boolean available() {
        try { return active() && link.connected(); } catch (RuntimeException | LinkageError failed) { return false; }
    }

    /** Internal, not API. */
    public void start() {
        if (subscription != null) return;
        try { subscription = link.subscribe(CHANNEL, (server, payload) -> plugin.tasks().now(() -> receive(server, payload))); }
        catch (RuntimeException | LinkageError unavailable) { subscription = null; }
    }

    /** Internal, not API. */
    public void stop() {
        if (subscription == null) return;
        try { subscription.close(); } catch (Exception ignored) { /* Core closes it on stop anyway */ }
        subscription = null;
    }

    /** After a delivered message: lines of network channels go to the other servers. Any thread. Internal, not API. */
    public void after(Delivery delivery) {
        if (delivery.channel.scope() != Channel.Scope.NETWORK || !available()) return;
        try {
            link.broadcast(CHANNEL, encode(new Message(delivery.channel.id(), link.serverName(), delivery.sender.getUniqueId(),
                    delivery.sender.getName(), delivery.discordText())));
        } catch (RuntimeException | LinkageError failed) {
            plugin.getLogger().log(Level.FINE, "Network chat line not sent", failed);
        }
    }

    /** Internal, not API. */
    public static byte[] encode(Message message) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream(); DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeUTF(message.channel());
            out.writeUTF(DiscordText.cut(message.server() == null ? "" : message.server(), 32));
            out.writeLong(message.sender().getMostSignificantBits());
            out.writeLong(message.sender().getLeastSignificantBits());
            out.writeUTF(DiscordText.cut(message.name(), 32));
            out.writeUTF(DiscordText.cut(message.text(), MAX_TEXT));
            out.flush();
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** The message, or null for anything that is not a valid line of this version. Internal, not API. */
    public static Message decode(byte[] payload) {
        if (payload == null || payload.length < 2 || payload.length > 8192) return null;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            if (in.readByte() != VERSION) return null;
            String channel = in.readUTF();
            String server = in.readUTF();
            UUID sender = new UUID(in.readLong(), in.readLong());
            String name = in.readUTF();
            String text = ChatService.clean(in.readUTF());
            if (!channel.matches(Channel.ID_PATTERN) || name.isBlank() || text.isEmpty() || in.available() > 0) return null;
            return new Message(channel, DiscordText.cut(server, 32), sender, DiscordText.cut(name, 32), DiscordText.cut(text, MAX_TEXT));
        } catch (IOException | RuntimeException broken) {
            return null;
        }
    }

    /** A line from another server (server thread). */
    void receive(String fromServer, byte[] payload) {
        if (!active()) return;
        Message message = decode(payload);
        if (message == null) return;
        Settings s = plugin.service().settings();
        Channel channel = s.channel(message.channel());
        if (channel == null || channel.scope() != Channel.Scope.NETWORK) return;
        String text = message.text();
        if (!s.filter.empty()) {
            WordFilter.Result filtered = s.filter.apply(text);
            if (filtered.matched()) {
                if (s.filterAction == Settings.FilterAction.BLOCK) return;
                text = filtered.text();
            }
        }
        String server = message.server().isBlank() ? (fromServer == null ? "?" : fromServer) : message.server();
        var lang = plugin.lang();
        var platform = plugin.core().compat().platform();
        ChatTabs tabs = plugin.tabs();
        Set<String> keys = tabs == null ? Set.of(TabBook.channelKey(channel.id())) : tabs.keys(channel);
        for (Player player : Bukkit.getOnlinePlayers()) {
            Profile profile = plugin.profiles().cached(player.getUniqueId());
            if (profile == null || profile.recovery || s.ignoreEnabled && profile.ignores(message.sender())) continue;
            if (!DiscordEvents.receives(s, channel, player::hasPermission, player.getWorld().getName(), profile)) continue;
            plugin.recordLine(player.getUniqueId(), channel.id(), message.name(), text);
            if (tabs != null) {
                boolean hidden = tabs.hides(player.getUniqueId(), keys, false, false);
                tabs.arrived(player.getUniqueId(), keys, false, false, false);
                if (hidden) continue;
            }
            Component line = render(channel, channel.label(lang, lang.language(player)), server, message.name(), text);
            if (tabs != null && tabs.decorates()) line = tabs.decorateChannelLine(player, channel, line);
            platform.sendMessage(player, plugin.service().clientTab(channel, line));
        }
        if (s.consoleLog) platform.sendMessage(Bukkit.getConsoleSender(), render(channel, channel.displayName(), server, message.name(), text));
        plugin.chatLog().log(channel.id(), "[" + server + "] " + message.name() + ": " + text);
        if (tabs != null) for (Player player : Bukkit.getOnlinePlayers()) plugin.tabsChanged(player);
    }

    Component render(Channel channel, String label, String server, String name, String text) {
        TextColor colour = Formats.color(channel.color());
        Component body = Component.text(text);
        if (colour != null) body = body.color(colour);
        return Formats.render(format, null,
                Placeholder.component("channel", Formats.render(channel.localizedTag(), null, Placeholder.unparsed("channel_name", label),
                        Placeholder.unparsed("group_name", ""))),
                Placeholder.unparsed("channel_name", label),
                Placeholder.unparsed("server", server),
                Placeholder.unparsed("name", name),
                Placeholder.component("message", body));
    }
}
