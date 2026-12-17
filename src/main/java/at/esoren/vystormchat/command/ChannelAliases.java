package at.esoren.vystormchat.command;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.ChatService;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Maintains the configured channel shortcuts on the server thread only. Internal, not API. */
public final class ChannelAliases {
    private final ChatPlugin plugin;
    private final Map<String, Command> aliasCommands = new HashMap<>();

    /** Internal, not API. */
    public ChannelAliases(ChatPlugin plugin) { this.plugin = plugin; }

    /** Channel commands from the config (/g, /l ...), added to the server's command map; existing commands win. Internal, not API. */
    public void registerAliases() {
        var map = plugin.core().compat().platform().getCommandMap();
        var desired = new java.util.HashSet<String>();
        plugin.service().settings().channels.values().forEach(channel -> desired.addAll(channel.aliases()));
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
                plugin.getLogger().warning("Could not remove retired chat aliases: " + unavailable.getMessage());
            }
        }
        for (Channel channel : plugin.service().settings().channels.values()) {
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
                if (!map.register(plugin.owner().getName().toLowerCase(Locale.ROOT), command)) {
                    plugin.getLogger().info("/" + alias + " already belongs to another plugin; use /" + plugin.owner().getName().toLowerCase(Locale.ROOT) + ":" + alias);
                }
            }
        }
    }

    /** Internal, not API. */
    public String shortcut(Channel channel) {
        for (String alias : channel.aliases()) {
            Command registered = aliasCommands.get(alias);
            if (registered != null && plugin.core().compat().platform().getCommandMap().getCommand(alias) == registered) return "/" + alias;
        }
        return "/channel " + channel.id();
    }

    private void aliasCommand(CommandSender sender, String alias, String[] args) {
        if (!(sender instanceof Player player)) { plugin.lang().send(sender, "player-only"); return; }
        if (plugin.refuse(player, Settings.Feature.CHAT)) return;
        Channel channel = null;
        for (Channel candidate : plugin.service().settings().channels.values()) if (candidate.aliases().contains(alias)) channel = candidate;
        if (channel == null) { plugin.lang().send(player, "channel-unknown", "channel", alias); return; }
        if (args.length == 0) plugin.focus(player, channel);
        else plugin.sendTo(player, channel, String.join(" ", args), ChatService.Source.COMMAND);
    }
}
