package at.esoren.vystormchat.profile;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/** Applies player settings, spy and ignore actions on the server thread only. Internal, not API. */
public final class PlayerActions {
    private PlayerActions() {}

    /** Internal, not API. */
    public static void openSettings(ChatPlugin plugin, Player player) {
        if (plugin.refuse(player, Settings.Feature.CHAT)) return;
        try {
            if (!plugin.core().settings().openSection(player, "vystormchat:chat")) plugin.lang().send(player, "settings-unavailable");
        } catch (RuntimeException unavailable) {
            plugin.lang().send(player, "settings-unavailable");
        }
    }

    /** Internal, not API. */
    public static void toggleSpy(ChatPlugin plugin, Player player) {
        if (plugin.refuse(player, Settings.Feature.SOCIAL_SPY)) return;
        if (!player.hasPermission("vystormchat.spy")) { plugin.lang().send(player, "no-permission"); return; }
        Profile profile = plugin.profiles().get(player.getUniqueId());
        profile.spy(!profile.spy());
        plugin.lang().send(player, profile.spy() ? "spy-on" : "spy-off");
        plugin.settingsChanged(player);
    }

    /** Internal, not API. */
    public static void ignoreCommand(ChatPlugin plugin, Player player, String name, boolean ignore) {
        if (plugin.refuse(player, Settings.Feature.IGNORE)) return;
        if (name.matches("discord:[0-9]{1,20}")) {
            if (!player.hasPermission("vystormchat.ignore")) { plugin.lang().send(player, "no-permission"); return; }
            Profile profile = plugin.profiles().get(player.getUniqueId());
            String id = name.substring(8);
            boolean changed = ignore ? profile.ignoredDiscord.add(id) : profile.ignoredDiscord.remove(id);
            if (changed) profile.markDirty();
            plugin.lang().send(player, ignore ? "ignore-on" : "ignore-off", "player", name);
            return;
        }
        OfflinePlayer target = offline(plugin, name);
        if (target == null) { plugin.lang().send(player, "player-unknown", "player", name); return; }
        setIgnore(plugin, player, target, ignore);
    }

    /** Internal, not API. */
    public static void toggleIgnore(ChatPlugin plugin, Player player, OfflinePlayer target) {
        setIgnore(plugin, player, target, !plugin.profiles().get(player.getUniqueId()).ignores(target.getUniqueId()));
    }

    /** Internal, not API. */
    public static void setIgnore(ChatPlugin plugin, Player player, OfflinePlayer target, boolean ignore) {
        if (!player.hasPermission("vystormchat.ignore")) { plugin.lang().send(player, "no-permission"); return; }
        if (plugin.refuse(player, Settings.Feature.IGNORE)) return;
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName();
        if (target.getUniqueId().equals(player.getUniqueId())) { plugin.lang().send(player, "ignore-self"); return; }
        Profile profile = plugin.profiles().get(player.getUniqueId());
        if (ignore && !profile.ignores(target.getUniqueId()) && target.getPlayer() != null
                && target.getPlayer().hasPermission("vystormchat.ignore.exempt")) {
            plugin.lang().send(player, "ignore-exempt", "player", name);
            return;
        }
        if (!profile.setIgnore(target.getUniqueId(), ignore)) {
            plugin.lang().send(player, ignore ? "ignore-already-on" : "ignore-already-off", "player", name);
            return;
        }
        plugin.lang().send(player, ignore ? "ignore-on" : "ignore-off", "player", name);
    }

    /** A player by name: online first, then players who were on this server before (no web lookup). Internal, not API. */
    public static OfflinePlayer offline(ChatPlugin plugin, String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        OfflinePlayer cached = plugin.core().compat().platform().getOfflinePlayerIfCached(name);
        return cached != null && (cached.hasPlayedBefore() || cached.isOnline()) ? cached : null;
    }
}
