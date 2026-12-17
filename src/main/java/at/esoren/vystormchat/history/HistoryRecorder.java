package at.esoren.vystormchat.history;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Delivery;
import at.esoren.vystormchat.chat.Visibility;
import at.esoren.vystormchat.network.ChatNetwork;
import at.esoren.vystormchat.profile.Profile;
import at.esoren.vystormchat.tabs.ChatTabs;

import java.util.UUID;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Records deliveries on any thread and refreshes the dock on the player thread. Internal, not API. */
public final class HistoryRecorder {
    private HistoryRecorder() {}

    /** Keeps an accepted channel message for the chat HUD and the history screen. Any thread; nothing happens while both are off. Internal, not API. */
    public static void recordHistory(ChatPlugin plugin, Delivery delivery) {
        ChatNetwork relay = plugin.network();
        if (relay != null) relay.after(delivery);
        ChatTabs chatTabs = plugin.tabs();
        if (chatTabs != null && chatTabs.active()) {
            java.util.Set<String> keys = chatTabs.keys(delivery.channel);
            UUID sender = delivery.sender.getUniqueId();
            for (var viewer : delivery.reach.entrySet())
                if (viewer.getValue() == Visibility.Reach.NORMAL)
                    chatTabs.arrived(viewer.getKey(), keys, false, delivery.mentions(viewer.getKey()), viewer.getKey().equals(sender));
            for (UUID id : delivery.reach.keySet()) { Player p = plugin.getServer().getPlayer(id); if (p != null) plugin.tasks().entity(p, () -> plugin.tabsChanged(p)); }
        }
        ChatHistory store = plugin.history();
        Settings current = plugin.service() == null ? null : plugin.service().settings();
        if (store == null || current == null || !recording(current)) return;
        String text = delivery.discordText();
        UUID sender = delivery.sender.getUniqueId();
        for (var viewer : delivery.reach.entrySet()) {
            if (viewer.getValue() != Visibility.Reach.NORMAL) continue;
            UUID id = viewer.getKey();
            Profile profile = plugin.profiles().cached(id);
            String focus = profile == null || profile.focus().isEmpty() ? current.defaultChannel : profile.focus();
            store.add(id, new ChatHistory.Entry(delivery.time, delivery.channel.id(), delivery.sender.getName(), text, delivery.mentions(id), id.equals(sender)), focus);
        }
    }

    /** The history keeps lines while the HUD, the history screen or the chat tabs (replay when switching) need them. */
    static boolean recording(Settings settings) {
        return settings.active(Settings.Feature.CHAT_HUD) || settings.active(Settings.Feature.CHAT_HISTORY) || settings.active(Settings.Feature.CHAT_TABS);
    }

    /** A line that did not pass the chat pipeline (network, Discord) for one viewer's history. Any thread. Internal, not API. */
    public static void recordLine(ChatPlugin plugin, UUID viewer, String channel, String name, String text) {
        ChatHistory store = plugin.history();
        Settings current = plugin.service() == null ? null : plugin.service().settings();
        if (store == null || current == null || !recording(current)) return;
        Profile profile = plugin.profiles().cached(viewer);
        String focus = profile == null || profile.focus().isEmpty() ? current.defaultChannel : profile.focus();
        store.add(viewer, new ChatHistory.Entry(System.currentTimeMillis(), channel, name, text, false, false), focus);
    }

    /** The chat tabs changed for this player: the dock tile mirrors them. Server thread. Internal, not API. */
    public static void tabsChanged(ChatPlugin plugin, Player player) {
        if (plugin.hud() != null) plugin.hud().refresh(player);
    }

    /** Keeps a private message for both sides (their private tab). Any thread. Internal, not API. */
    public static void recordPrivate(ChatPlugin plugin, CommandSender from, CommandSender to, String plain) {
        if (plugin.tabs() != null) plugin.tabs().privateMessage(from, to);
        ChatHistory store = plugin.history();
        Settings current = plugin.service() == null ? null : plugin.service().settings();
        if (store == null || current == null || !recording(current)) return;
        long now = System.currentTimeMillis();
        if (from instanceof Player sender) store.add(sender.getUniqueId(), new ChatHistory.Entry(now, ChatHistory.PM, to.getName(), plain, false, true), "");
        if (to instanceof Player receiver) store.add(receiver.getUniqueId(), new ChatHistory.Entry(now, ChatHistory.PM, from.getName(), plain, false, false), "");
    }

    /** Internal, not API. */
    public static void forgetHistory(ChatPlugin plugin, UUID player) {
        if (plugin.history() != null) plugin.history().forget(player);
        if (plugin.hud() != null) plugin.hud().forget(player);
        if (plugin.tabs() != null) plugin.tabs().forget(player);
    }
}
