package at.esoren.vystormchat.tablist;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The players of the other servers as the last snapshots told us. A server's snapshot replaces everything known about
 * that server, so a player who left is gone with the next snapshot; a server that stays silent for longer than the
 * timeout, says goodbye or leaves the network loses all its players. Server thread only.
 */
final class TabRoster {
    private record Known(Map<UUID, TabEntry> players, long seen) {}

    private final Map<String, Known> servers = new LinkedHashMap<>();
    private long changes;

    /** Counts every change, so a caller can tell whether anything moved since it last looked. */
    long changes() { return changes; }

    /** Replaces everything known about {@code server}; players are tagged with the server's id. */
    void apply(String server, List<TabEntry> players, long now, int max) {
        if (server == null || server.isBlank()) return;
        Map<UUID, TabEntry> next = new LinkedHashMap<>();
        for (TabEntry entry : players) {
            if (next.size() >= max) break;
            next.put(entry.id(), new TabEntry(entry.id(), entry.name(), entry.group(), entry.prefix(), entry.suffix(), server, entry.world(), entry.ping(), true));
        }
        String key = server.toLowerCase(Locale.ROOT);
        Known before = servers.get(key);
        servers.put(key, new Known(next, now));
        if (before == null || !before.players.equals(next)) changes++;
    }

    /** A refresh without changes (the server is still there). */
    void touch(String server, long now) {
        Known known = servers.get(server.toLowerCase(Locale.ROOT));
        if (known != null) servers.put(server.toLowerCase(Locale.ROOT), new Known(known.players, now));
    }

    boolean remove(String server) {
        boolean removed = servers.remove(server.toLowerCase(Locale.ROOT)) != null;
        if (removed) changes++;
        return removed;
    }

    void clear() {
        if (!servers.isEmpty()) changes++;
        servers.clear();
    }

    /** Forgets servers that were silent longer than {@code timeoutMillis}; returns how many. */
    int expire(long now, long timeoutMillis) {
        int before = servers.size();
        servers.values().removeIf(known -> now - known.seen > timeoutMillis);
        if (servers.size() != before) changes++;
        return before - servers.size();
    }

    /** Keeps only the servers the network still lists (names compared without case); returns how many were dropped. */
    int retain(Set<String> live) {
        Set<String> lower = new java.util.HashSet<>();
        for (String name : live) lower.add(name.toLowerCase(Locale.ROOT));
        int before = servers.size();
        servers.keySet().removeIf(name -> !lower.contains(name));
        if (servers.size() != before) changes++;
        return before - servers.size();
    }

    /** Every known remote player. */
    List<TabEntry> players() {
        List<TabEntry> out = new ArrayList<>();
        for (Known known : servers.values()) out.addAll(known.players.values());
        return out;
    }

    boolean isEmpty() { return servers.isEmpty(); }
}
