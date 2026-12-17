package at.esoren.vystormchat.tablist;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;

/**
 * The tab list module's settings read from the {@code tablist} section of config.yml (immutable). The switches
 * (module, header, names, network, sections) live in {@link Settings.Feature}; this record holds everything else.
 * Server thread only.
 */
record TabConfig(String serverName, int updateTicks, List<String> header, List<String> footer, String nameFormat, String remoteFormat,
                 String sectionServer, String sectionWorld, List<String> rankOrder, Map<String, String> groupColors,
                 List<Sort> sort, boolean groupServers, boolean groupWorlds, Map<String, String> serverNames,
                 Set<String> hiddenServers, Set<String> hiddenWorlds, int ttlSeconds, int maxPerServer) {

    /** What players are ordered by inside a section, in the configured order. */
    enum Sort { RANK, NAME, PING, WORLD }

    static final String DEFAULT_NAME = "<prefix><group_color><player></group_color><suffix>";
    static final String DEFAULT_REMOTE = "<dark_gray>[<server>]</dark_gray> <prefix><group_color><player></group_color><suffix>";
    static final String DEFAULT_SECTION_SERVER = "<gold><bold>» <server></bold> <gray>(<count>)";
    static final String DEFAULT_SECTION_WORLD = "<aqua>  <world> <gray>(<count>)";

    TabConfig {
        header = List.copyOf(header);
        footer = List.copyOf(footer);
        rankOrder = List.copyOf(rankOrder);
        groupColors = Map.copyOf(groupColors);
        sort = List.copyOf(sort);
        serverNames = Map.copyOf(serverNames);
        hiddenServers = Set.copyOf(hiddenServers);
        hiddenWorlds = Set.copyOf(hiddenWorlds);
    }

    /** Defaults for a missing or empty section. */
    static TabConfig defaults() { return parse(null); }

    static TabConfig parse(ConfigurationSection section) {
        if (section == null) section = new org.bukkit.configuration.file.YamlConfiguration();
        List<Sort> sort = new ArrayList<>();
        for (String word : lower(section.getStringList("sort"))) {
            try { Sort key = Sort.valueOf(word.toUpperCase(Locale.ROOT)); if (!sort.contains(key)) sort.add(key); }
            catch (IllegalArgumentException unknown) { /* ignored: an unknown key never breaks the list */ }
        }
        if (sort.isEmpty()) sort = List.of(Sort.RANK, Sort.NAME);
        List<String> by = lower(section.getStringList("group-by"));
        Map<String, String> colors = new LinkedHashMap<>();
        ConfigurationSection groups = section.getConfigurationSection("group-colors");
        if (groups != null) for (String key : groups.getKeys(false)) colors.put(key.toLowerCase(Locale.ROOT), groups.getString(key, ""));
        Map<String, String> servers = new LinkedHashMap<>();
        ConfigurationSection names = section.getConfigurationSection("network.server-names");
        if (names != null) for (String key : names.getKeys(false)) servers.put(key.toLowerCase(Locale.ROOT), names.getString(key, key));
        return new TabConfig(
                section.getString("server-name", "").trim(),
                Math.clamp(section.getInt("update-ticks", 20), 10, 600),
                textList(section, "header.lines"), textList(section, "footer.lines"),
                text(section.getString("names.format"), DEFAULT_NAME),
                text(section.getString("network.format"), DEFAULT_REMOTE),
                text(section.getString("sections.server"), DEFAULT_SECTION_SERVER),
                text(section.getString("sections.world"), DEFAULT_SECTION_WORLD),
                lower(section.getStringList("rank-order")), colors, sort,
                by.contains("server"), by.contains("world"), servers,
                Set.copyOf(lower(section.getStringList("network.hide-servers"))),
                Set.copyOf(lower(section.getStringList("hide-worlds"))),
                Math.clamp(section.getInt("network.timeout-seconds", 30), 5, 600),
                Math.clamp(section.getInt("network.max-players-per-server", 200), 1, 500));
    }

    private static String text(String value, String fallback) { return value == null || value.isBlank() ? fallback : value; }

    private static List<String> textList(ConfigurationSection section, String path) {
        List<String> out = new ArrayList<>();
        for (String line : section.getStringList(path)) if (line != null) out.add(line);
        return out;
    }

    private static List<String> lower(List<String> values) {
        List<String> out = new ArrayList<>();
        for (String value : values) if (value != null && !value.isBlank()) out.add(value.trim().toLowerCase(Locale.ROOT));
        return out;
    }

    /** The readable name of a server (config map first, then the id itself). */
    String serverLabel(String id) {
        if (id == null || id.isEmpty()) return "";
        return serverNames.getOrDefault(id.toLowerCase(Locale.ROOT), id);
    }

    /** Position of a group in {@code rank-order} (0 = top); groups not listed come after all listed ones. */
    int rank(String group) {
        int index = rankOrder.indexOf(group == null ? "" : group.toLowerCase(Locale.ROOT));
        return index < 0 ? rankOrder.size() : index;
    }
}
