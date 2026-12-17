package at.esoren.vystormchat.tablist;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Sorting and grouping of the tab list, without any server calls. The result is a flat list of rows from top to
 * bottom: players, and optionally section header rows per server and per world. Every row has an {@code order}
 * (higher = further up, as the client sorts), so the same list can be applied to real and fake entries alike.
 * May be used on any thread.
 */
final class TabLayout {
    enum Kind { PLAYER, SERVER, WORLD }

    /** Order of the first row; later rows count down from it. */
    static final int TOP = 30000;

    /**
     * @param entry   the player of a PLAYER row, else null
     * @param server  the server of the row (all kinds)
     * @param world   the world of a WORLD row or PLAYER row, else ""
     * @param count   players in the section of a header row, else 0
     * @param fakeId  the id under which the row is sent as a fake entry (a stable id, never the real player's id)
     */
    record Row(Kind kind, TabEntry entry, String server, String world, int count, int order, UUID fakeId) {}

    private TabLayout() {}

    /** The id of a fake entry for a player on another server; never equal to the real player's id. */
    static UUID fakeId(String server, UUID player) {
        return UUID.nameUUIDFromBytes(("vystormchat-tab:player:" + server.toLowerCase(Locale.ROOT) + ":" + player).getBytes(StandardCharsets.UTF_8));
    }

    static UUID sectionId(Kind kind, String server, String world) {
        return UUID.nameUUIDFromBytes(("vystormchat-tab:" + kind + ":" + server.toLowerCase(Locale.ROOT) + ":" + world.toLowerCase(Locale.ROOT))
                .getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @param entries     everyone to list; the {@code server} of local players must be the local server's id
     * @param localServer id of this server (listed first)
     * @param sections    true: draw header rows for the groups that {@code config} asks for
     */
    static List<Row> arrange(List<TabEntry> entries, String localServer, TabConfig config, boolean sections) {
        List<TabEntry> shown = new ArrayList<>();
        for (TabEntry entry : entries) {
            if (config.hiddenServers().contains(entry.server().toLowerCase(Locale.ROOT)) && entry.remote()) continue;
            if (config.hiddenWorlds().contains(entry.world().toLowerCase(Locale.ROOT))) continue;
            shown.add(entry);
        }
        Comparator<TabEntry> byPlayer = playerOrder(config);
        List<Row> rows = new ArrayList<>();
        if (!config.groupServers() && !config.groupWorlds()) {
            shown.sort(byPlayer.thenComparing(TabEntry::server, String.CASE_INSENSITIVE_ORDER));
            for (TabEntry entry : shown) rows.add(player(entry, 0));
        } else if (config.groupServers()) {
            Map<String, List<TabEntry>> byServer = new TreeMap<>(serverOrder(localServer, config));
            for (TabEntry entry : shown) byServer.computeIfAbsent(entry.server(), key -> new ArrayList<>()).add(entry);
            for (var server : byServer.entrySet()) {
                if (sections && byServer.size() > 1) rows.add(header(Kind.SERVER, server.getKey(), "", server.getValue().size()));
                group(rows, server.getValue(), config, sections, byPlayer);
            }
        } else {
            group(rows, shown, config, sections, byPlayer.thenComparing(TabEntry::server, String.CASE_INSENSITIVE_ORDER));
        }
        List<Row> ordered = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            ordered.add(new Row(row.kind, row.entry, row.server, row.world, row.count, TOP - i, row.fakeId));
        }
        return ordered;
    }

    /** Players of one list, split into worlds when asked (worlds in name order, each with its header). */
    private static void group(List<Row> rows, List<TabEntry> members, TabConfig config, boolean sections, Comparator<TabEntry> byPlayer) {
        if (!config.groupWorlds()) {
            members.sort(byPlayer);
            for (TabEntry entry : members) rows.add(player(entry, 0));
            return;
        }
        Map<String, List<TabEntry>> byWorld = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (TabEntry entry : members) byWorld.computeIfAbsent(entry.world(), key -> new ArrayList<>()).add(entry);
        for (var world : byWorld.entrySet()) {
            String server = world.getValue().getFirst().server();
            boolean sameServer = world.getValue().stream().allMatch(entry -> entry.server().equals(server));
            if (sections) rows.add(header(Kind.WORLD, sameServer ? server : "", world.getKey(), world.getValue().size()));
            world.getValue().sort(byPlayer);
            for (TabEntry entry : world.getValue()) rows.add(player(entry, 0));
        }
    }

    private static Row player(TabEntry entry, int order) {
        return new Row(Kind.PLAYER, entry, entry.server(), entry.world(), 0, order, entry.remote() ? fakeId(entry.server(), entry.id()) : entry.id());
    }

    private static Row header(Kind kind, String server, String world, int count) {
        return new Row(kind, null, server, world, count, 0, sectionId(kind, server, world));
    }

    /** This server first, then the others by name. */
    private static Comparator<String> serverOrder(String localServer, TabConfig config) {
        return (a, b) -> {
            boolean localA = a.equalsIgnoreCase(localServer), localB = b.equalsIgnoreCase(localServer);
            if (localA != localB) return localA ? -1 : 1;
            int byLabel = config.serverLabel(a).compareToIgnoreCase(config.serverLabel(b));
            return byLabel != 0 ? byLabel : a.compareToIgnoreCase(b);
        };
    }

    /** The configured sort keys in order; the player name always decides last, then the id, so the order is stable. */
    static Comparator<TabEntry> playerOrder(TabConfig config) {
        Comparator<TabEntry> result = null;
        for (TabConfig.Sort key : config.sort()) {
            Comparator<TabEntry> next = switch (key) {
                case RANK -> Comparator.comparingInt((TabEntry entry) -> config.rank(entry.group()));
                case NAME -> Comparator.comparing(TabEntry::name, String.CASE_INSENSITIVE_ORDER);
                case PING -> Comparator.comparingInt(TabEntry::ping);
                case WORLD -> Comparator.comparing(TabEntry::world, String.CASE_INSENSITIVE_ORDER);
            };
            result = result == null ? next : result.thenComparing(next);
        }
        Comparator<TabEntry> tail = Comparator.comparing(TabEntry::name, String.CASE_INSENSITIVE_ORDER).thenComparing(TabEntry::id);
        return result == null ? tail : result.thenComparing(tail);
    }

    /** A sort name for clients that cannot order by the numeric order (older than 1.21.2): rows sort by this, ascending. */
    static String sortName(int order) {
        return "~" + String.format(Locale.ROOT, "%05d", Math.clamp(TOP * 2 - order, 0, 99999));
    }

    /** Rows grouped by server in row order (for the footer fallback): server id → player names. */
    static Map<String, List<String>> namesByServer(List<TabEntry> entries) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (TabEntry entry : entries) out.computeIfAbsent(entry.server(), key -> new ArrayList<>()).add(entry.name());
        return out;
    }
}
