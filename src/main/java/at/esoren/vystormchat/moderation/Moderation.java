package at.esoren.vystormchat.moderation;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.discord.DiscordEvents;
import at.esoren.vystormchat.messaging.PrivateMessages;
import at.esoren.vystormchat.moderation.internal.Durations;
import at.esoren.vystormchat.moderation.storage.MuteStore;
import at.esoren.vystormchat.moderation.storage.ReportStore;

import java.util.HashMap;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Applies chat limits and durable mute decisions on the server thread only. Internal, not API. */
public final class Moderation {
    private Moderation() {}

    /** Internal, not API. */
    public static void clearChat(ChatPlugin plugin, CommandSender by) {
        if (plugin.refuse(by, Settings.Feature.CLEAR_CHAT)) return;
        if (!by.hasPermission("vystormchat.clearchat")) { plugin.lang().send(by, "no-permission"); return; }
        int lines = plugin.service().settings().clearLines;
        Component blank = Component.text(" ");
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (!player.hasPermission("vystormchat.clearchat.exempt")) for (int i = 0; i < lines; i++) plugin.core().compat().platform().sendMessage(player, blank);
            plugin.lang().send(player, "chat-cleared", "player", by.getName());
        }
        plugin.lang().send(by instanceof Player ? plugin.getServer().getConsoleSender() : by, "chat-cleared", "player", by.getName());
        plugin.chatLog().log("moderation", by.getName() + " cleared the chat");
    }

    /** Internal, not API. */
    public static void slowMode(ChatPlugin plugin, CommandSender by, Channel channel, int seconds) {
        if (plugin.refuse(by, Settings.Feature.SLOW_MODE)) return;
        if (!by.hasPermission("vystormchat.slowmode")) { plugin.lang().send(by, "no-permission"); return; }
        String key = channel == null ? ChatService.SLOW_ALL : channel.id();
        var values = new HashMap<>(plugin.service().slowModes());
        if (seconds == 0) values.remove(key); else values.put(key, seconds);
        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
        values.forEach(yaml::set);
        try { plugin.core().data().files().write(plugin.getDataFolder().toPath().resolve("slow-mode.yml"), yaml); }
        catch (java.io.IOException failed) { plugin.lang().send(by, "reports.result-unavailable"); return; }
        plugin.service().slowMode(channel == null ? null : channel.id(), seconds);
        String where = channel == null ? plugin.lang().plain(by, "all-channels") : channel.displayName();
        for (Player viewer : plugin.getServer().getOnlinePlayers()) {
            if (viewer == by || viewer.hasPermission("vystormchat.bypass.cooldown")) continue;
            if (channel != null && (!DiscordEvents.receives(plugin.service().settings(), channel, viewer::hasPermission,
                    viewer.getWorld().getName(), plugin.profiles().cached(viewer.getUniqueId()))
                    || plugin.service().writeProblem(channel, plugin.states().get(viewer.getUniqueId()), viewer) != null)) continue;
            slowNotice(plugin, viewer, channel);
        }
        slowNotice(plugin, by, channel);
        plugin.chatLog().log("moderation", by.getName() + " set slow mode " + seconds + "s (" + where + ")");
    }

    private static void slowNotice(ChatPlugin plugin, CommandSender to, Channel channel) {
        int effective = plugin.service().slowMode(channel == null ? null : channel.id());
        String where = channel == null ? plugin.lang().plain(to, "all-channels") : channel.displayName();
        plugin.lang().send(to, effective > 0 ? "slow-mode-on" : "slow-mode-off", "time", Durations.format(effective * 1000L), "channel", where);
        if (channel != null && plugin.service().slowMode(null) > plugin.service().slowModes().getOrDefault(channel.id(), 0))
            plugin.lang().send(to, "slow-mode-on", "time", Durations.format(effective * 1000L), "channel", plugin.lang().plain(to, "all-channels"));
        if (channel == null) for (var entry : plugin.service().slowModes().entrySet()) {
            Channel override = plugin.service().settings().channel(entry.getKey());
            if (override != null && entry.getValue() > effective && (!(to instanceof Player p)
                    || DiscordEvents.receives(plugin.service().settings(), override, p::hasPermission, p.getWorld().getName(), plugin.profiles().cached(p.getUniqueId()))))
                plugin.lang().send(to, "slow-mode-on", "time", Durations.format(entry.getValue() * 1000L), "channel", override.displayName());
        }
    }

    /** Internal, not API. */
    public static void restoreSlowMode(ChatPlugin plugin) {
        var file = new java.io.File(plugin.getDataFolder(), "slow-mode.yml");
        if (!file.isFile()) return;
        var yaml = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
        for (String id : yaml.getKeys(false)) {
            int value = yaml.getInt(id);
            if (value > 0 && value <= 3600) plugin.service().slowMode(id, value);
        }
    }

    /** @param millis 0 = until unmuted */
    public static void mute(ChatPlugin plugin, CommandSender by, OfflinePlayer target, long millis, String reason) {
        MuteStore.Mute existing = plugin.mutes().active(target.getUniqueId(), System.currentTimeMillis());
        if (existing != null && by instanceof Player player && by.hasPermission("vystormchat.mute") && !plugin.off(Settings.Feature.MUTES)) {
            String proposed = millis == 0 ? plugin.lang().plain(by, "permanent") : Durations.format(millis);
            String current = existing.permanent() ? plugin.lang().plain(by, "permanent") : Durations.format(existing.remaining(System.currentTimeMillis()));
            String summary = existing.name() + " — " + current + " " + existing.reason() + " → " + proposed + " " + reason;
            plugin.core().dialogs().confirm(plugin.owner(), player, plugin.lang().ref("dialog.mute-title"), net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().escapeTags(summary),
                    () -> { if (existing.equals(plugin.mutes().active(target.getUniqueId(), System.currentTimeMillis()))) applyMute(plugin, by, target, millis, reason); },
                    () -> {}, Player::isOnline);
        } else applyMute(plugin, by, target, millis, reason);
    }

    /** Internal, not API. */
    public static boolean applyMute(ChatPlugin plugin, CommandSender by, OfflinePlayer target, long millis, String reason) {
        if (!by.hasPermission("vystormchat.mute")) { plugin.lang().send(by, "no-permission"); return false; }
        if (plugin.refuse(by, Settings.Feature.MUTES)) return false;
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName();
        Player online = target.getPlayer();
        if (online != null && online.hasPermission("vystormchat.mute.exempt") && !(by instanceof org.bukkit.command.ConsoleCommandSender)) {
            plugin.lang().send(by, "mute-exempt", "player", name);
            return false;
        }
        long now = System.currentTimeMillis();
        MuteStore.Mute mute = new MuteStore.Mute(target.getUniqueId(), name, now, millis <= 0 ? 0 : now + millis, reason == null ? "" : reason, by.getName(), online == null && !(by instanceof org.bukkit.command.ConsoleCommandSender));
        String expiry = mute.permanent() ? "permanent" : java.time.Instant.ofEpochMilli(mute.until()).toString();
        if (!plugin.mutes().changeDurably(target.getUniqueId(), mute, moderationEvent(by, "/mute " + expiry))) {
            plugin.lang().send(by, "reports.result-unavailable");
            return false;
        }
        String time = millis <= 0 ? plugin.lang().plain(by, "permanent") : Durations.format(millis);
        String shownReason = mute.reason().isBlank() ? "-" : mute.reason();
        plugin.lang().send(by, "mute-done", "player", name, "time", time, "reason", shownReason);
        if (online != null) {
            ChatService.Denied denied = plugin.service().muted(mute, now);
            plugin.lang().send(online, denied.key(), denied.placeholders());
        }
        for (Player staff : plugin.getServer().getOnlinePlayers())
            if (staff != by && staff.hasPermission("vystormchat.notify"))
                plugin.lang().send(staff, "staff-muted", "player", name, "by", by.getName(), "time", millis <= 0 ? plugin.lang().plain(staff, "permanent") : Durations.format(millis), "reason", shownReason);
        plugin.chatLog().log("moderation", by.getName() + " muted " + name + " (" + time + "): " + shownReason);
        return true;
    }

    /** Internal, not API. */
    public static boolean unmute(ChatPlugin plugin, CommandSender by, OfflinePlayer target) {
        if (!by.hasPermission("vystormchat.mute")) { plugin.lang().send(by, "no-permission"); return false; }
        if (plugin.refuse(by, Settings.Feature.MUTES)) return false;
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName();
        if (plugin.mutes().active(target.getUniqueId(), System.currentTimeMillis()) == null) { plugin.lang().send(by, "not-muted", "player", name); return false; }
        if (!plugin.mutes().changeDurably(target.getUniqueId(), null, moderationEvent(by, "/unmute"))) { plugin.lang().send(by, "reports.result-unavailable"); return false; }
        plugin.lang().send(by, "unmute-done", "player", name);
        Player online = target.getPlayer();
        if (online != null && online != by) plugin.lang().send(online, "unmuted");
        plugin.chatLog().log("moderation", by.getName() + " unmuted " + name);
        return true;
    }

    private static ReportStore.Entry moderationEvent(CommandSender by, String action) {
        UUID actor = by instanceof Player p ? p.getUniqueId() : PrivateMessages.CONSOLE;
        return new ReportStore.Entry(System.currentTimeMillis(), actor, "outcome", by.getName() + " " + action);
    }
}
