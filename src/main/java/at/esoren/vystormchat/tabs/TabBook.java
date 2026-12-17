package at.esoren.vystormchat.tabs;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The chat tabs of one player (1.25.0, Warframe-like channel tabs): which tab is selected, the open private
 * conversation tabs, unread counts and mention marks per tab, and when the clickable tab line was last sent. Pure, no
 * Bukkit, so the whole tab logic is unit tested. Callers synchronize on the instance.
 *
 * <p>Tab keys: {@code all}, {@code discord}, {@code c.<channel id>} and {@code p.<lower-case player name>}.
 * Use on any thread while holding the book lock.
 * Internal, not API.
 */
public final class TabBook {
    /** Internal, not API. */
    public static final String ALL = "all", DISCORD = "discord";
    static final String CHANNEL_PREFIX = "c.", PM_PREFIX = "p.", CLOSE_PREFIX = "x.";

    /** Internal, not API. */
    public static String channelKey(String channelId) { return CHANNEL_PREFIX + channelId; }

    static String pmKey(String name) { return PM_PREFIX + name.toLowerCase(Locale.ROOT); }

    static boolean isPm(String key) { return key != null && key.startsWith(PM_PREFIX); }

    static boolean isChannel(String key) { return key != null && key.startsWith(CHANNEL_PREFIX); }

    /** What happened to one line for this player. */
    record Arrival(boolean visible, boolean unread) {}

    /** How a tab looks right now. Internal, not API. */
    public enum Mark { IDLE, SELECTED, UNREAD, MENTION }

    private String selected = ALL;
    /** Open private tabs, oldest first: key -> name as written. */
    private final LinkedHashMap<String, String> pms = new LinkedHashMap<>();
    private final Map<String, Integer> unread = new HashMap<>();
    private final Set<String> mentions = new HashSet<>();
    private int linesSince;
    private boolean dirty = true;
    /** A tab started to blink (first unread or first mention) since the last tab line. */
    private boolean newMark;
    private long lastLineAt;

    String selected() { return selected; }

    /** The open private tabs, oldest first, with the names as written. */
    List<String> pmNames() { return new ArrayList<>(pms.values()); }

    boolean hasPm(String key) { return pms.containsKey(key); }

    String pmName(String key) { return pms.get(key); }

    int unread(String key) { return unread.getOrDefault(key, 0); }

    boolean mention(String key) { return mentions.contains(key); }

    int unreadTotal() {
        int sum = 0;
        for (int value : unread.values()) sum += value;
        return sum;
    }

    boolean anyMention() { return !mentions.isEmpty(); }

    Mark mark(String key) {
        if (key.equals(selected)) return Mark.SELECTED;
        if (mentions.contains(key)) return Mark.MENTION;
        return unread(key) > 0 ? Mark.UNREAD : Mark.IDLE;
    }

    /**
     * Whether a line is shown in the vanilla chat. With the filter off every line is shown (tabs only count). With it
     * on, the "All" tab shows everything; another tab shows only its own lines, the player's own lines, and (when
     * {@code alwaysShowPrivate}) private messages and mentions of the player.
     */
    boolean visible(Set<String> keys, boolean pm, boolean mention, boolean own, boolean filter, boolean alwaysShowPrivate) {
        if (!filter || own || ALL.equals(selected) || keys.contains(selected)) return true;
        return alwaysShowPrivate && (pm || mention);
    }

    /**
     * Books one line that reached this player. A line counts as read when its tab is selected, or when "All" is
     * selected and it is neither private nor a mention (both keep blinking until their tab is opened). Own lines never
     * count. Returns whether the line was shown and whether it raised an unread count.
     */
    Arrival arrive(Set<String> keys, boolean pm, boolean mention, boolean own, boolean filter, boolean alwaysShowPrivate, int cap) {
        boolean shown = visible(keys, pm, mention, own, filter, alwaysShowPrivate);
        boolean seen = own || keys.contains(selected) || ALL.equals(selected) && !pm && !mention;
        if (!seen) {
            for (String key : keys) {
                if (unread(key) == 0 || (pm || mention) && !mentions.contains(key)) newMark = true;
                unread.merge(key, 1, (a, b) -> Math.min(cap, a + b));
                if (pm || mention) mentions.add(key);
            }
            dirty = true;
        }
        if (shown) linesSince++;
        return new Arrival(shown, !seen);
    }

    /** Selects a tab and marks it read. "All" also marks every channel tab read (it shows them), private tabs stay. */
    void select(String key) {
        selected = key;
        clear(key);
        if (ALL.equals(key)) {
            for (String other : new ArrayList<>(unread.keySet())) if (!isPm(other)) clear(other);
        }
        dirty = true;
    }

    void clear(String key) {
        unread.remove(key);
        mentions.remove(key);
    }

    /**
     * Opens (or moves to the end) the private tab of {@code name}; with more than {@code max} open, the oldest one that
     * is not selected and has nothing unread goes, then the oldest not selected. Returns true when the tab is new.
     */
    boolean openPm(String name, int max) {
        String key = pmKey(name);
        boolean fresh = pms.remove(key) == null;
        pms.put(key, name);
        dirty = true;
        while (pms.size() > Math.max(1, max)) {
            String drop = null;
            for (String candidate : pms.keySet())
                if (!candidate.equals(selected) && !candidate.equals(key) && unread(candidate) == 0) { drop = candidate; break; }
            if (drop == null) for (String candidate : pms.keySet())
                if (!candidate.equals(selected) && !candidate.equals(key)) { drop = candidate; break; }
            if (drop == null) break;
            closePm(drop);
        }
        return fresh;
    }

    /** Closes a private tab; when it was selected, "All" is selected. Returns true when it was open. */
    boolean closePm(String key) {
        if (pms.remove(key) == null) return false;
        clear(key);
        if (key.equals(selected)) selected = ALL;
        dirty = true;
        return true;
    }

    /** Something changed that the tab line should show (a reload, a group join). */
    void touch() { dirty = true; }

    /**
     * Whether the tab line should be sent again: something changed since the last one, at least {@code minLines} lines
     * pushed it up the chat (or a tab started to blink, whose state the old line cannot show), and {@code minMillis}
     * passed. This keeps the line in reach without flooding the chat.
     */
    boolean due(long now, int minLines, long minMillis) {
        return (dirty && linesSince >= minLines || newMark) && now - lastLineAt >= minMillis;
    }

    /** Whether the last tab line was drawn with Core's chat look (chips); null before the first line. */
    private Boolean lineLook;

    /** Internal, not API. */
    public Boolean lineLook() { return lineLook; }

    /** Internal, not API. */
    public void lineLook(boolean look) { lineLook = look; }

    void lineSent(long now) {
        linesSince = 0;
        dirty = false;
        newMark = false;
        lastLineAt = now;
    }

    int linesSince() { return linesSince; }

    boolean dirty() { return dirty; }
}
