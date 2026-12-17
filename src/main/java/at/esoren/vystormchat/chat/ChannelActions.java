package at.esoren.vystormchat.chat;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.profile.PlayerState;
import at.esoren.vystormchat.profile.Profile;

import java.util.ArrayList;
import org.bukkit.entity.Player;

/** Handles channel selection, listening and one-off sends on the server thread only. Internal, not API. */
public final class ChannelActions {
    private ChannelActions() {}

    /** A new profile starts in the default channel. A lost or hidden focus requires a new selection. Internal, not API. */
    public static Channel focus(ChatPlugin plugin, Player player) {
        Settings settings = plugin.service().settings();
        Profile profile = plugin.profiles().cached(player.getUniqueId());
        if (profile == null || profile.recovery) return null;
        Channel channel = profile.focus().isEmpty() ? settings.defaultChannel() : settings.channel(profile.focus());
        return channel != null && channel.writable(player::hasPermission) && ChatService.listens(settings, profile, channel) ? channel : null;
    }

    /** Internal, not API. */
    public static void focus(ChatPlugin plugin, Player player, Channel channel) { focus(plugin, player, channel, true); }

    /** Sets the write channel; false (and the reason told) when the player may not write there. Internal, not API. */
    public static boolean focus(ChatPlugin plugin, Player player, Channel channel, boolean announce) {
        PlayerState state = plugin.states().get(player.getUniqueId());
        if (state == null) state = plugin.states().join(player);
        if (plugin.off(Settings.Feature.FAMILY_LINKS) && ChatService.familyLink(channel)) {
            // name the switch, as sending into the channel does (the admin needs to find it)
            plugin.lang().send(player, "feature-needs", "switch", Settings.Feature.FAMILY_LINKS.path, "name", plugin.lang().plain(player, Settings.Feature.FAMILY_LINKS.label()));
            return false;
        }
        String problem = plugin.service().writeProblem(channel, state, player);
        if (problem != null) { plugin.lang().send(player, problem, "channel", channel.label(plugin.lang(), plugin.lang().language(player))); return false; }
        Profile profile = plugin.profiles().get(player.getUniqueId());
        profile.focus(channel.id());
        if (!profile.listening(channel)) profile.listen(channel, true);
        if (announce) plugin.lang().send(player, "channel-focused", "channel", channel.label(plugin.lang(), plugin.lang().language(player)));
        plugin.settingsChanged(player);
        if (announce && plugin.tabs() != null && plugin.tabs().active()) plugin.tabs().followFocus(player, channel);
        return true;
    }

    /** Internal, not API. */
    public static void listen(ChatPlugin plugin, Player player, Channel channel, boolean on) {
        if (plugin.refuse(player, Settings.Feature.CHANNEL_CHOICE)) return;
        if (!channel.leavable()) { plugin.lang().send(player, "channel-not-leavable", "channel", channel.label(plugin.lang(), plugin.lang().language(player))); return; }
        if (on && !channel.readable(player::hasPermission)) { plugin.lang().send(player, "channel-no-read", "channel", channel.label(plugin.lang(), plugin.lang().language(player))); return; }
        boolean hidingFocus = !on && channel.equals(focus(plugin, player));
        plugin.profiles().get(player.getUniqueId()).listen(channel, on);
        if (hidingFocus) {
            plugin.profiles().get(player.getUniqueId()).focus(":"); // Outside the channel ID grammar: explicitly awaiting a choice.
            plugin.lang().send(player, "choose-focus");
        }
        plugin.lang().send(player, on ? "channel-shown" : "channel-hidden", "channel", channel.label(plugin.lang(), plugin.lang().language(player)));
        plugin.settingsChanged(player);
    }

    /** Sends one message into a channel from a command (also /vtrade); server thread. Internal, not API. */
    public static void sendTo(ChatPlugin plugin, Player player, Channel channel, String text, ChatService.Source source) {
        ChatService.Outcome outcome = plugin.service().prepare(player, channel, text, source, new ArrayList<>(plugin.getServer().getOnlinePlayers()));
        switch (outcome) {
            case ChatService.Denied denied -> plugin.lang().send(player, denied.key(), denied.placeholders());
            case ChatService.Ignored ignored -> { }
            case ChatService.Forward forward -> plugin.service().forwarded(player, forward);
            case ChatService.Deliver deliver -> plugin.service().deliver(deliver.delivery());
        }
    }
}
