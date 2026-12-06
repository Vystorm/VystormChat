package at.esoren.vystormchat;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Anti-spam: blocks the same message again within a time (ignoring case, spaces and punctuation), too many messages
 * in a short time (flood), shortens letters repeated too often and lowers shouting (caps). Thread-safe per player.
 */
final class SpamGuard {
    record Settings(boolean enabled, long repeatMillis, int floodMessages, long floodMillis, int capsMinLength,
                    int capsMaxPercent, boolean capsBlock, int maxRepeatedChars) {
        static final Settings OFF = new Settings(false, 0, 0, 0, 0, 100, false, 0);
    }

    enum Verdict { OK, REPEAT, FLOOD, CAPS }

    /** Outcome: a verdict and the (possibly changed) text. */
    record Result(Verdict verdict, String text, long waitMillis) {
        Result(Verdict verdict, String text) { this(verdict, text, 0); }
        boolean blocked() { return verdict != Verdict.OK; }
    }

    private static final class History {
        final Deque<Long> times = new ArrayDeque<>();
        final Map<String, Recent> recent = new java.util.HashMap<>();
    }

    private record Recent(String normalized, long at) {}

    private final Map<String, History> histories = new ConcurrentHashMap<>();
    private volatile Settings settings = Settings.OFF;

    void configure(Settings settings) { this.settings = settings; }

    Settings settings() { return settings; }

    /** Forgets a player (all their keys: chat and private messages). */
    void forget(UUID player) { String prefix = player.toString(); histories.keySet().removeIf(key -> key.startsWith(prefix)); }

    /**
     * Checks a message; on OK it is recorded. The text comes back with caps lowered and repeated letters shortened
     * (when configured), so it should be used instead of the original.
     */
    Result check(UUID player, String text, long now) { return check(player.toString(), text, now); }

    /** Like {@link #check(UUID, String, long)} for one conversation, e.g. "uuid:msg:other" for private messages. */
    Result check(String key, String text, long now) {
        Result result = inspect(key, "", text, now);
        if (!result.blocked()) accepted(key, "", result.text(), now);
        return result;
    }

    void accepted(String key, String channel, String text, long now) {
        Settings s = settings;
        if (!s.enabled() || s.repeatMillis() <= 0) return;
        History h = histories.computeIfAbsent(key, id -> new History());
        synchronized (h) {
            h.recent.values().removeIf(previous -> now - previous.at() >= s.repeatMillis());
            h.recent.put(channel, new Recent(normalize(text), now));
        }
    }

    String transform(String text) {
        Settings s = settings;
        String changed = s.maxRepeatedChars() > 0 ? collapse(text, s.maxRepeatedChars()) : text;
        return !s.capsBlock() && shouting(changed, s.capsMinLength(), s.capsMaxPercent()) ? lowerShouting(changed) : changed;
    }

    Result inspect(String key, String channel, String text, long now) {
        Settings s = settings;
        if (!s.enabled()) return new Result(Verdict.OK, text);
        String changed = transform(text);
        if (s.capsBlock() && shouting(changed, s.capsMinLength(), s.capsMaxPercent())) return new Result(Verdict.CAPS, changed);
        History history = histories.computeIfAbsent(key, id -> new History());
        synchronized (history) {
            if (s.floodMessages() > 0 && s.floodMillis() > 0) {
                while (!history.times.isEmpty() && now - history.times.peekFirst() >= s.floodMillis()) history.times.pollFirst();
                if (history.times.size() >= s.floodMessages()) return new Result(Verdict.FLOOD, changed);
            }
            String normalized = normalize(changed);
            Recent previous = history.recent.get(channel);
            if (previous != null && !normalized.isEmpty() && normalized.equals(previous.normalized()) && now - previous.at() < s.repeatMillis())
                return new Result(Verdict.REPEAT, changed, s.repeatMillis() - (now - previous.at()));
            if (s.floodMessages() > 0 && s.floodMillis() > 0) history.times.addLast(now);
        }
        return new Result(Verdict.OK, changed);
    }

    /** Lower case without spaces and punctuation, so "Hello!" and "hello" count as the same. */
    static String normalize(String text) {
        StringBuilder out = new StringBuilder(text.length());
        text.toLowerCase(Locale.ROOT).codePoints().filter(Character::isLetterOrDigit).forEach(out::appendCodePoint);
        return out.toString();
    }

    /** Shortens runs of the same character longer than {@code max} to {@code max} ("heeeeeey" → "heeeey" for 4). */
    static String collapse(String text, int max) {
        return transformWords(text, (word, first) -> collapseWord(word, max));
    }

    private static String collapseWord(String text, int max) {
        StringBuilder out = new StringBuilder(text.length());
        int run = 0, previous = -1;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            run = cp == previous ? run + 1 : 1;
            previous = cp;
            if (!Character.isLetter(cp) || run <= max) out.appendCodePoint(cp);
        }
        return out.toString();
    }

    /** At least {@code minLength} letters and more than {@code maxPercent} % of them upper case. */
    static boolean shouting(String text, int minLength, int maxPercent) {
        if (maxPercent >= 100) return false;
        int letters = 0, upper = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isLetter(c)) continue;
            letters++;
            if (Character.isUpperCase(c)) upper++;
        }
        return letters >= Math.max(1, minLength) && upper * 100 > maxPercent * letters;
    }

    /** Lower case, but the first letter of the message stays as written. Words with digits (e.g. "1.21.8") are fine. */
    static String lowerShouting(String text) {
        if (text.isEmpty()) return text;
        return transformWords(text, (word, first) -> first ? word.substring(0, 1) + word.substring(1).toLowerCase(Locale.ROOT) : word.toLowerCase(Locale.ROOT));
    }

    private static final java.util.regex.Pattern TOKEN = java.util.regex.Pattern.compile("\\S+");

    private static final java.util.regex.Pattern CAMEL_CASE = java.util.regex.Pattern.compile("\\p{Ll}\\p{Lu}");

    private static String transformWords(String text, java.util.function.BiFunction<String, Boolean, String> change) {
        var matcher = TOKEN.matcher(text);
        return matcher.replaceAll(match -> {
            String word = match.group();
            boolean identifier = CAMEL_CASE.matcher(word).find() || word.codePoints().anyMatch(c -> Character.isDigit(c) || "_@/:.=".indexOf(c) >= 0);
            return java.util.regex.Matcher.quoteReplacement(identifier ? word : change.apply(word, match.start() == 0));
        });
    }
}
