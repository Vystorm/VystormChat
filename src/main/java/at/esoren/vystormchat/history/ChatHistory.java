package at.esoren.vystormchat.history;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The last messages each player received, per channel, with unread counts (1.24.0). It feeds the chat HUD and the
 * history screen. Pure memory, no Bukkit: any thread may add, the server thread reads. Private messages live in the
 * pseudo channel {@link #PM}. A message is "unread" until the player focuses its channel, opens it in the history screen
 * or already had that channel in focus when it arrived; own messages never count.
 * Internal, not API.
 */
public final class ChatHistory {
    /** The channel id of private messages (no real channel id can start with an at sign). Internal, not API. */
    public static final String PM = "@pm";
    static final int MIN_SIZE = 20, MAX_SIZE = 300;

    /**
     * One received line. {@code name} is the sender (for private messages the other side); {@code own} marks lines the
     * viewer wrote themselves.
     * Internal, not API.
     */
    public record Entry(long time, String channel, String name, String text, boolean mention, boolean own) {
        /** Internal, not API. */
        public boolean pm() { return PM.equals(channel); }
    }

    private static final class Box {
        final ArrayDeque<Entry> entries = new ArrayDeque<>();
        final Map<String, Integer> unread = new HashMap<>();
        long lastAt;
        boolean changed;
    }

    private final Map<UUID, Box> boxes = new ConcurrentHashMap<>();
    private volatile int size = 100;

    /** Internal, not API. */
    public void size(int value) { size = Math.clamp(value, MIN_SIZE, MAX_SIZE); }

    /** Internal, not API. */
    public int size() { return size; }

    /** Adds a line for one viewer. {@code focus} is the channel the viewer currently reads and writes (may be null). Internal, not API. */
    public void add(UUID viewer, Entry entry, String focus) {
        Box box = boxes.computeIfAbsent(viewer, id -> new Box());
        synchronized (box) {
            box.entries.addFirst(entry);
            while (box.entries.size() > size) box.entries.removeLast();
            if (!entry.own() && !entry.channel().equals(focus)) box.unread.merge(entry.channel(), 1, (a, b) -> Math.min(size, a + b));
            box.lastAt = entry.time();
            box.changed = true;
        }
    }

    /** The newest {@code limit} lines over all channels, newest first. Internal, not API. */
    public List<Entry> recent(UUID viewer, int limit) {
        Box box = boxes.get(viewer);
        if (box == null || limit <= 0) return List.of();
        synchronized (box) {
            List<Entry> out = new ArrayList<>(Math.min(limit, box.entries.size()));
            for (Entry entry : box.entries) { if (out.size() >= limit) break; out.add(entry); }
            return out;
        }
    }

    /** The newest {@code limit} lines of one channel, newest first. Internal, not API. */
    public List<Entry> channel(UUID viewer, String channel, int limit) {
        Box box = boxes.get(viewer);
        if (box == null || limit <= 0) return List.of();
        synchronized (box) {
            List<Entry> out = new ArrayList<>();
            for (Entry entry : box.entries) {
                if (out.size() >= limit) break;
                if (entry.channel().equals(channel)) out.add(entry);
            }
            return out;
        }
    }

    /** Internal, not API. */
    public int unread(UUID viewer, String channel) {
        Box box = boxes.get(viewer);
        if (box == null) return 0;
        synchronized (box) { return box.unread.getOrDefault(channel, 0); }
    }

    int unreadTotal(UUID viewer) {
        Box box = boxes.get(viewer);
        if (box == null) return 0;
        synchronized (box) { return box.unread.values().stream().mapToInt(Integer::intValue).sum(); }
    }

    /** Marks one channel read; the HUD redraws without the count. Internal, not API. */
    public void markRead(UUID viewer, String channel) {
        Box box = boxes.get(viewer);
        if (box == null) return;
        synchronized (box) { if (box.unread.remove(channel) != null) box.changed = true; }
    }

    /** Time of the newest line the viewer got, 0 when none. */
    long lastAt(UUID viewer) {
        Box box = boxes.get(viewer);
        if (box == null) return 0;
        synchronized (box) { return box.lastAt; }
    }

    /** True once after something new arrived or was read; the HUD redraws on it. */
    boolean takeChanged(UUID viewer) {
        Box box = boxes.get(viewer);
        if (box == null) return false;
        synchronized (box) {
            boolean was = box.changed;
            box.changed = false;
            return was;
        }
    }

    void forget(UUID viewer) { boxes.remove(viewer); }

    void clear() { boxes.clear(); }

    /**
     * Ticks the HUD stays visible: it fades {@code fadeSeconds} after the newest line. Zero or less means it is
     * gone. Pure, so the timing is tested without a server.
     */
    static long remainingTicks(long lastAt, long now, int fadeSeconds) {
        if (lastAt <= 0) return 0;
        long left = lastAt + fadeSeconds * 1000L - now;
        return left <= 0 ? 0 : Math.max(1, (left + 49) / 50);
    }
}
