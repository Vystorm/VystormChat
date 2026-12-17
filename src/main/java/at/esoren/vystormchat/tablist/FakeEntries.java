package at.esoren.vystormchat.tablist;

import java.util.Collection;
import java.util.UUID;
import org.bukkit.entity.Player;

/**
 * Entries in a player's tab list that belong to no player on this server (players of other servers, section headers).
 * Server thread only. Implementations never throw: a failing call reports false and the module stops using them.
 * Internal, not API.
 */
public interface FakeEntries {
    /** Whether fake entries work on this server. */
    boolean available();

    /** Whether the server sends the numeric list order (Minecraft 1.21.2 and later), so entries sort by {@code order}. */
    boolean ordered();

    boolean add(Player viewer, Collection<TabDiff.Fake> fakes);

    /** Changes text, order and latency of entries the viewer already has. */
    boolean update(Player viewer, Collection<TabDiff.Fake> fakes);

    boolean remove(Player viewer, Collection<UUID> ids);

    /** No fake entries: the module then lists other servers in the footer instead. */
    FakeEntries NONE = new FakeEntries() {
        @Override public boolean available() { return false; }
        @Override public boolean ordered() { return false; }
        @Override public boolean add(Player viewer, Collection<TabDiff.Fake> fakes) { return false; }
        @Override public boolean update(Player viewer, Collection<TabDiff.Fake> fakes) { return false; }
        @Override public boolean remove(Player viewer, Collection<UUID> ids) { return false; }
    };
}
