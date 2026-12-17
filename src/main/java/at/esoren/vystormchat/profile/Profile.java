package at.esoren.vystormchat.profile;

import at.esoren.vystormchat.alerts.KeywordAlerts;
import at.esoren.vystormchat.chat.Channel;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Chat settings of one player: focus channel, channels left or joined, ignored players and personal options.
 * Read from the async chat thread and changed on the server thread, so every field is safe to share.
 * Server thread only for Bukkit operations. Snapshot reads may run on any thread.
 * Internal, not API.
 */
public final class Profile {
    /** Internal, not API. */
    public final UUID id;
    private volatile String focus = "";
    /** Channels the player left (auto-join channels) or joined (opt-in channels). Internal, not API. */
    public final Set<String> left = ConcurrentHashMap.newKeySet();
    final Set<String> joined = ConcurrentHashMap.newKeySet();
    /** Internal, not API. */
    public final Set<UUID> ignored = ConcurrentHashMap.newKeySet();
    private volatile boolean mentionSound = true, messageSound = true, timestamps = false, allowMessages = true, spy = false;
    private volatile List<String> keywords = List.of();
    private volatile boolean keywordAlerts = true;
    private volatile boolean dirty;

    /** Internal, not API. */
    public List<String> keywords() { return keywords; }

    /** Internal, not API. */
    public boolean keywordAlerts() { return keywordAlerts; }

    /** Internal, not API. */
    public void keywordAlerts(boolean value) { keywordAlerts = value; dirty = true; }

    /** Internal, not API. */
    public synchronized boolean addKeyword(String text, int limit) {
        String keyword = KeywordAlerts.normalize(text);
        if (!KeywordAlerts.valid(keyword) || keywords.size() >= Math.clamp(limit, 1, KeywordAlerts.MAX_KEYWORDS)
                || keywords.stream().anyMatch(existing -> existing.equalsIgnoreCase(keyword))) return false;
        var next = new java.util.ArrayList<>(keywords);
        next.add(keyword);
        keywords = List.copyOf(next);
        dirty = true;
        return true;
    }

    /** Internal, not API. */
    public synchronized boolean removeKeyword(String text) {
        String keyword = KeywordAlerts.normalize(text);
        var next = keywords.stream().filter(existing -> !existing.equalsIgnoreCase(keyword)).toList();
        if (next.size() == keywords.size()) return false;
        keywords = next;
        dirty = true;
        return true;
    }

    /** Internal, not API. */
    public Profile(UUID id) { this.id = id; }

    /** Internal, not API. */
    public String focus() { return focus; }

    /** Internal, not API. */
    public void focus(String channel) { focus = channel == null ? "" : channel; dirty = true; }

    private volatile boolean keywordSound = true;
    /** Internal, not API. */
    public boolean keywordSound() { return keywordSound; }
    /** Internal, not API. */
    public void keywordSound(boolean value) { keywordSound = value; dirty = true; }

    private volatile boolean hud = true;
    /** Internal, not API. */
    public boolean hud() { return hud; }
    /** Internal, not API. */
    public void hud(boolean value) { hud = value; dirty = true; }

    private volatile boolean mentionBar = true;
    /** Internal, not API. */
    public boolean mentionBar() { return mentionBar; }
    /** Internal, not API. */
    public void mentionBar(boolean value) { mentionBar = value; dirty = true; }

    /** Internal, not API. */
    public boolean mentionSound() { return mentionSound; }

    /** Internal, not API. */
    public void mentionSound(boolean value) { mentionSound = value; dirty = true; }

    /** Internal, not API. */
    public boolean messageSound() { return messageSound; }

    /** Internal, not API. */
    public void messageSound(boolean value) { messageSound = value; dirty = true; }

    /** Internal, not API. */
    public boolean timestamps() { return timestamps; }

    /** Internal, not API. */
    public void timestamps(boolean value) { timestamps = value; dirty = true; }

    /** Internal, not API. */
    public boolean allowMessages() { return allowMessages; }

    /** Internal, not API. */
    public void allowMessages(boolean value) { allowMessages = value; dirty = true; }

    /** Internal, not API. */
    public boolean spy() { return spy; }

    /** Internal, not API. */
    public void spy(boolean value) { spy = value; dirty = true; }

    /** Whether the player receives this channel (auto-join channels until left, others once joined). Internal, not API. */
    public boolean listening(Channel channel) {
        if (!channel.leavable()) return true;
        return channel.autoJoin() ? !left.contains(channel.id()) : joined.contains(channel.id());
    }

    /** Internal, not API. */
    public void listen(Channel channel, boolean on) {
        if (on) { left.remove(channel.id()); joined.add(channel.id()); }
        else { joined.remove(channel.id()); left.add(channel.id()); }
        dirty = true;
    }

    private final java.util.Map<String, String> disclosedRoutes = new java.util.concurrent.ConcurrentHashMap<>();

    /** Internal, not API. */
    public boolean firstDiscordPost(String channel, String destination) {
        if (destination.equals(disclosedRoutes.put(channel, destination))) return false;
        markDirty();
        return true;
    }

    /** Internal, not API. */
    public boolean recovery;
    /** Internal, not API. */
    public final java.util.Set<String> ignoredDiscord = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Internal, not API. */
    public boolean ignores(UUID other) { return recovery || ignored.contains(other); }

    boolean setIgnore(UUID other, boolean ignore) {
        boolean changed = ignore ? ignored.add(other) : ignored.remove(other);
        if (changed) dirty = true;
        return changed;
    }

    /** Toggles ignoring; returns the new state. Internal, not API. */
    public boolean toggleIgnore(UUID other) {
        dirty = true;
        if (ignored.remove(other)) return false;
        ignored.add(other);
        return true;
    }

    /** Internal, not API. */
    public void markDirty() { dirty = true; }

    /** Internal, not API. */
    public boolean takeDirty() {
        boolean was = dirty;
        dirty = false;
        return was;
    }

    // ------------------------------------------------------------------ YAML

    /** Internal, not API. */
    public String toYaml() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("version", 1);
        yaml.set("focus", focus);
        disclosedRoutes.forEach((channel, route) -> yaml.set("discord-notices." + channel, route));
        yaml.set("left", sorted(left));
        yaml.set("joined", sorted(joined));
        yaml.set("ignored", ignored.stream().map(UUID::toString).sorted().toList());
        yaml.set("keyword-sound", keywordSound);
        yaml.set("mention-bar", mentionBar);
        yaml.set("chat-hud", hud);
        yaml.set("ignored-discord", java.util.List.copyOf(ignoredDiscord));
        yaml.set("mention-sound", mentionSound);
        yaml.set("message-sound", messageSound);
        yaml.set("timestamps", timestamps);
        yaml.set("allow-messages", allowMessages);
        yaml.set("spy", spy);
        yaml.set("keywords", keywords);
        yaml.set("keyword-alerts", keywordAlerts);
        return yaml.saveToString();
    }

    private static List<String> sorted(Set<String> values) {
        List<String> list = new java.util.ArrayList<>(values);
        Collections.sort(list);
        return list;
    }

    /** Parses a profile; throws {@link org.bukkit.configuration.InvalidConfigurationException} for broken YAML. Internal, not API. */
    public static Profile fromYaml(UUID id, String text) throws org.bukkit.configuration.InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        Profile profile = new Profile(id);
        var notices = yaml.getConfigurationSection("discord-notices");
        if (notices != null) for (String channel : notices.getKeys(false)) {
            String route = notices.getString(channel);
            if (channel.matches(Channel.ID_PATTERN) && route != null) profile.disclosedRoutes.put(channel, route);
        }
        profile.focus = yaml.getString("focus", "").toLowerCase(Locale.ROOT);
        for (String channel : yaml.getStringList("left")) profile.left.add(channel.toLowerCase(Locale.ROOT));
        for (String channel : yaml.getStringList("joined")) profile.joined.add(channel.toLowerCase(Locale.ROOT));
        for (String other : yaml.getStringList("ignored")) {
            try { profile.ignored.add(UUID.fromString(other.trim())); } catch (IllegalArgumentException skipped) { /* broken entry */ }
        }
        profile.ignoredDiscord.addAll(yaml.getStringList("ignored-discord"));
        profile.mentionSound = yaml.getBoolean("mention-sound", true);
        profile.keywordSound = yaml.getBoolean("keyword-sound", profile.mentionSound);
        profile.mentionBar = yaml.getBoolean("mention-bar", true);
        profile.hud = yaml.getBoolean("chat-hud", true);
        profile.messageSound = yaml.getBoolean("message-sound", true);
        profile.timestamps = yaml.getBoolean("timestamps", false);
        profile.allowMessages = yaml.getBoolean("allow-messages", true);
        profile.spy = yaml.getBoolean("spy", false);
        for (String keyword : yaml.getStringList("keywords")) profile.addKeyword(keyword, KeywordAlerts.MAX_KEYWORDS);
        profile.keywordAlerts = yaml.getBoolean("keyword-alerts", true);
        profile.dirty = false;
        return profile;
    }
}
