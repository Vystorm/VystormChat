package at.esoren.vystormchat.tablist;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;

/** What one viewer's fake entries need to become the wanted ones. Pure; the lifecycle of fake entries is decided here. May be used on any thread. */
final class TabDiff {
    /**
     * A fake entry of the player list.
     *
     * @param sortName the name of the entry's profile (up to 16 characters); clients before 1.21.2 sort by it
     * @param order    higher = further up (clients from 1.21.2 sort by it before the name)
     */
    record Fake(UUID id, String sortName, Component display, int order, int ping) {}

    /** Entries to send, entries whose text, order or latency changed, and ids to take away. */
    record Diff(List<Fake> add, List<Fake> update, List<UUID> remove) {
        boolean isEmpty() { return add.isEmpty() && update.isEmpty() && remove.isEmpty(); }
    }

    private TabDiff() {}

    /** The client draws four latency bars; a change within one step is not worth a packet. */
    static int pingStep(int ping) { return ping < 150 ? 0 : ping < 300 ? 1 : ping < 600 ? 2 : ping < 1000 ? 3 : 4; }

    /**
     * @param shown  what the viewer's client has now (id → entry)
     * @param wanted what it should have
     */
    static Diff compute(Map<UUID, Fake> shown, Collection<Fake> wanted) {
        List<Fake> add = new ArrayList<>(), update = new ArrayList<>();
        List<UUID> remove = new ArrayList<>();
        java.util.Set<UUID> keep = new java.util.HashSet<>();
        for (Fake fake : wanted) {
            keep.add(fake.id());
            Fake have = shown.get(fake.id());
            if (have == null) add.add(fake);
            else if (!have.sortName().equals(fake.sortName())) { remove.add(fake.id()); add.add(fake); }   // a profile name cannot change
            else if (!have.display().equals(fake.display()) || have.order() != fake.order() || pingStep(have.ping()) != pingStep(fake.ping())) update.add(fake);
        }
        for (UUID id : shown.keySet()) if (!keep.contains(id)) remove.add(id);
        return new Diff(add, update, remove);
    }
}
