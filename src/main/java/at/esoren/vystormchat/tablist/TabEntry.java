package at.esoren.vystormchat.tablist;

import java.util.UUID;

/**
 * One player of the tab list, local or on another server of the network.
 *
 * May be used on any thread.
 *
 * @param server the server id; empty for a local player (the layout fills in the local server's name)
 * @param remote true for a player on another server, shown as a fake entry
 */
record TabEntry(UUID id, String name, String group, String prefix, String suffix, String server, String world, int ping, boolean remote) {
    TabEntry {
        name = name == null ? "" : name;
        group = group == null ? "" : group;
        prefix = prefix == null ? "" : prefix;
        suffix = suffix == null ? "" : suffix;
        server = server == null ? "" : server;
        world = world == null ? "" : world;
        ping = Math.clamp(ping, 0, 9999);
    }

    TabEntry onServer(String serverId) { return new TabEntry(id, name, group, prefix, suffix, serverId, world, ping, remote); }
}
