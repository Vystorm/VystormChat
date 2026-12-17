package at.esoren.vystormchat.tablist;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.entity.Player;

/**
 * Remembers which fake entries each viewer's client has and brings them to the wanted state. A viewer who joins starts
 * empty; one who leaves is forgotten; an entry whose send failed is simply tried again next time. Server thread only.
 */
final class TabSync {
    private final FakeEntries fakes;
    private final Map<UUID, Map<UUID, TabDiff.Fake>> shown = new java.util.concurrent.ConcurrentHashMap<>();

    TabSync(FakeEntries fakes) { this.fakes = fakes; }

    /** What the viewer's client has now (a copy). */
    Map<UUID, TabDiff.Fake> shown(UUID viewer) { return Map.copyOf(shown.getOrDefault(viewer, Map.of())); }

    /** A viewer's client starts from scratch (join, server switch). */
    void forget(UUID viewer) { shown.remove(viewer); }

    /** Removes then clears: used when the module stops. */
    void clear(Player viewer) {
        Map<UUID, TabDiff.Fake> have = shown.remove(viewer.getUniqueId());
        if (have != null && !have.isEmpty()) fakes.remove(viewer, have.keySet());
    }

    /** Sends the difference; returns whether anything was sent. */
    boolean apply(Player viewer, Collection<TabDiff.Fake> wanted) {
        Map<UUID, TabDiff.Fake> have = shown.computeIfAbsent(viewer.getUniqueId(), id -> new HashMap<>());
        TabDiff.Diff diff = TabDiff.compute(have, wanted);
        if (diff.isEmpty()) return false;
        if (!diff.remove().isEmpty() && fakes.remove(viewer, diff.remove())) for (UUID id : diff.remove()) have.remove(id);
        // an entry re-added under a new profile name was removed first; the others are plain adds or updates
        if (!diff.add().isEmpty() && fakes.add(viewer, diff.add())) for (TabDiff.Fake fake : diff.add()) have.put(fake.id(), fake);
        if (!diff.update().isEmpty() && fakes.update(viewer, diff.update())) for (TabDiff.Fake fake : diff.update()) have.put(fake.id(), fake);
        return true;
    }
}
