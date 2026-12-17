package at.esoren.vystormchat.tablist;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * The exchange with the other servers: publishes this server's visible players when they change (and every few
 * seconds so a restarted server learns them), applies the snapshots of the others to the {@link TabRoster}, answers
 * requests, and forgets servers that left. Server thread only.
 * Internal, not API.
 */
public final class TabNetwork {
    /** The part of Core's network this class needs (a fake in tests, {@link CoreLink} in the plugin). Internal, not API. */
    public interface Link {
        boolean connected();
        String serverName();
        /** Names of the servers the network knows, this one included. */
        Collection<String> servers();
        /** Players on all connected servers together (also those without Vystorm Chat). */
        int networkPlayers();
        void broadcast(byte[] payload);
        /** Starts listening; the returned handle stops it. */
        AutoCloseable subscribe(BiConsumer<String, byte[]> listener);
    }

    static final long REPUBLISH_MILLIS = 10_000;

    private final Link link;
    private final TabRoster roster;
    private AutoCloseable subscription;
    private List<TabEntry> lastSent;
    private long lastSentAt;
    private boolean wasConnected, forceSend;
    private int timeoutSeconds = 30, max = 200;

    TabNetwork(Link link, TabRoster roster) { this.link = link; this.roster = roster; }

    void limits(int timeoutSeconds, int maxPerServer) { this.timeoutSeconds = timeoutSeconds; this.max = maxPerServer; }

    boolean connected() { return link.connected(); }

    int networkPlayers() { return link.networkPlayers(); }

    String serverName() { return link.serverName(); }

    void start() {
        if (subscription != null) return;
        subscription = link.subscribe(this::receive);
        forceSend = true;
    }

    /** Says goodbye to the others, stops listening and forgets everything learned. */
    void stop() {
        if (subscription == null) { roster.clear(); return; }
        if (link.connected()) link.broadcast(TabWire.simple(TabWire.Type.BYE));
        try { subscription.close(); } catch (Exception ignored) { /* closing twice is harmless */ }
        subscription = null;
        lastSent = null;
        roster.clear();
    }

    private void receive(String from, byte[] payload) {
        if (from == null || from.equalsIgnoreCase(link.serverName())) return;
        TabWire.Message message = TabWire.decode(payload);
        if (message == null) return;
        long now = System.currentTimeMillis();
        switch (message.type()) {
            case SNAPSHOT -> roster.apply(from, message.players(), now, max);
            case BYE -> roster.remove(from);
            case REQUEST -> forceSend = true;
        }
    }

    /**
     * Once per cycle. {@code visibleLocal} are this server's players that may be shown elsewhere.
     * Returns true when the roster changed since the last call (the caller redraws).
     */
    boolean pump(long now, List<TabEntry> visibleLocal) {
        long before = roster.changes();
        boolean connected = link.connected();
        if (connected && !wasConnected) {
            resubscribe();                                           // Core may have restarted its network since we subscribed
            link.broadcast(TabWire.simple(TabWire.Type.REQUEST));   // others answer with their snapshot
            forceSend = true;
        }
        if (!connected && wasConnected) roster.clear();
        wasConnected = connected;
        if (connected) {
            Set<String> live = new java.util.HashSet<>(link.servers());
            roster.retain(live);
            roster.expire(now, timeoutSeconds * 1000L);
            publish(now, visibleLocal, live.size() > 1);
        }
        return roster.changes() != before;
    }

    private void resubscribe() {
        if (subscription == null) return;
        try { subscription.close(); } catch (Exception ignored) { /* closing twice is harmless */ }
        subscription = link.subscribe(this::receive);
    }

    private void publish(long now, List<TabEntry> visibleLocal, boolean others) {
        if (!others) { lastSent = null; return; }
        List<TabEntry> current = new ArrayList<>(visibleLocal);
        boolean due = forceSend || lastSent == null || !lastSent.equals(current) || now - lastSentAt >= REPUBLISH_MILLIS;
        if (!due) return;
        link.broadcast(TabWire.snapshot(current));
        lastSent = current;
        lastSentAt = now;
        forceSend = false;
    }

    /** The names of every server in the network except this one, for the footer fallback and counts. */
    Collection<String> others() {
        List<String> out = new ArrayList<>();
        for (String name : link.servers()) if (!name.equalsIgnoreCase(link.serverName())) out.add(name);
        return out;
    }
}
