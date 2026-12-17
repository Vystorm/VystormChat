package at.esoren.vystormchat.chat;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import org.bukkit.event.EventPriority;

/**
 * Finds other plugins that format or re-send chat too, the most common cause of lines that come twice or in the
 * wrong format. Tells the console once (never the players): at server start which chat plugins are installed and which
 * plugins change chat after Vystorm Chat, and while running when another plugin replaced the chat renderer that
 * Vystorm Chat set. Switch: {@code compatibility-check.enabled}.
 * May be used on any thread.
 * Internal, not API.
 */
public final class ChatConflicts {
    /** Plugins whose main job is formatting chat (plugin.yml names). */
    static final List<String> FORMATTERS = List.of("EssentialsChat", "EssentialsXChat", "ChatControl", "ChatControlRed",
            "ChatControlPro", "VentureChat", "CarbonChat", "LPC", "ChatEx", "DeluxeChat", "ChatManager", "TownyChat",
            "HeroChat", "UltimateChat", "ChatFormatter", "ChatFormat", "AdvancedChat", "ChatItem");

    /** Plugins that only watch chat (relay, log) or are part of Vystorm: never a conflict. */
    static final Set<String> OBSERVERS = Set.of("vystorm_core", "VystormChat", "DiscordSRV", "EssentialsDiscord",
            "CoreProtect", "Plan", "LiteBans", "AdvancedBan", "Geyser-Spigot", "floodgate");

    /** One registered chat listener of another plugin. */
    record Listener(String plugin, EventPriority priority) {}

    private final Logger log;
    private final Set<String> warned = ConcurrentHashMap.newKeySet();
    /** The plugins that changed chat after us at start: the likely owner of a renderer of unknown origin. */
    private volatile List<String> suspects = List.of();

    /** Internal, not API. */
    public ChatConflicts(Logger log) { this.log = log; }

    /** The installed (enabled) chat formatting plugins, sorted. Pure. */
    static List<String> formatters(Collection<String> enabledPlugins) {
        Set<String> found = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String name : enabledPlugins) for (String known : FORMATTERS) if (known.equalsIgnoreCase(name)) found.add(name);
        return List.copyOf(found);
    }

    /**
     * Plugins that handle chat at the same or a later priority than Vystorm Chat (HIGH, HIGHEST) and so may replace
     * its format, cancel its lines or send their own. MONITOR listeners only watch. Pure.
     */
    static List<String> lateListeners(Collection<Listener> listeners) {
        Set<String> found = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Listener l : listeners) {
            if (l.plugin() == null || OBSERVERS.stream().anyMatch(o -> o.equalsIgnoreCase(l.plugin()))) continue;
            if (l.priority() == EventPriority.HIGH || l.priority() == EventPriority.HIGHEST) found.add(l.plugin());
        }
        return List.copyOf(found);
    }

    /** The start report; empty when nothing was found. Pure. */
    static List<String> report(List<String> formatters, List<String> late) {
        List<String> lines = new ArrayList<>();
        if (!formatters.isEmpty())
            lines.add("Another chat plugin is installed: " + String.join(", ", formatters) + ". Two chat plugins format the same"
                    + " messages, so players may see another format or lines twice. Switch off its chat formatting, or Vystorm"
                    + " Chat with chat.enabled: false.");
        List<String> others = new ArrayList<>(late);
        others.removeIf(name -> formatters.stream().anyMatch(f -> f.equalsIgnoreCase(name)));
        if (!others.isEmpty())
            lines.add("These plugins change chat after Vystorm Chat: " + String.join(", ", others) + ". If chat lines look"
                    + " different or come twice, check them first.");
        return lines;
    }

    /** Logs the start report once per server start. */
    void atStart(Collection<String> enabledPlugins, Collection<Listener> chatListeners) {
        List<String> formatters = formatters(enabledPlugins), late = lateListeners(chatListeners);
        Set<String> both = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        both.addAll(formatters);
        both.addAll(late);
        suspects = List.copyOf(both);
        for (String line : report(formatters, late)) log.warning(line);
    }

    /** Another plugin's renderer replaced ours on a delivered message: told once per plugin. */
    void rendererReplaced(String plugin) {
        String name = plugin != null && !plugin.isBlank() ? plugin
                : suspects.isEmpty() ? "another plugin" : "another plugin (probably " + String.join(" or ", suspects) + ")";
        if (!warned.add(name.toLowerCase(Locale.ROOT))) return;
        log.warning(name + " replaced Vystorm Chat's chat format: messages show in its format, without channel tags,"
                + " hover cards or mentions. Switch off its chat formatting, or Vystorm Chat with chat.enabled: false.");
    }

    /** Every registered chat listener (Paper's AsyncChatEvent when it exists, and the Bukkit chat event). */
    static List<Listener> registered() {
        List<Listener> out = new ArrayList<>();
        List<org.bukkit.event.HandlerList> lists = new ArrayList<>();
        lists.add(org.bukkit.event.player.AsyncPlayerChatEvent.getHandlerList());
        try {
            Object paper = Class.forName("io.papermc.paper.event.player.AsyncChatEvent").getMethod("getHandlerList").invoke(null);
            if (paper instanceof org.bukkit.event.HandlerList list) lists.add(list);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError spigot) { /* Spigot: Bukkit event only */ }
        for (org.bukkit.event.HandlerList list : lists)
            for (org.bukkit.plugin.RegisteredListener l : list.getRegisteredListeners())
                out.add(new Listener(l.getPlugin() == null ? null : l.getPlugin().getName(), l.getPriority()));
        return out;
    }

    /** The plugin that loaded {@code type}, or null. */
    static String pluginOf(Class<?> type) {
        try { return org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(type).getName(); }
        catch (RuntimeException | LinkageError notAPlugin) { return null; }
    }
}
