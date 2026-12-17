package at.esoren.vystormchat.alerts;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;

import java.util.UUID;

/**
 * The keyword actions shared by {@code /vchat keywords add|remove|pause|resume|test}, the keyword screen and its chest:
 * each answers with the same language key the command always replied with.
 * May be used on any thread.
 * Internal, not API.
 */
public final class Keywords {
    /** Internal, not API. */
    public record Reply(boolean ok, String key, Object... placeholders) {}

    private Keywords() { }

    /** Internal, not API. */
    public static Reply add(ChatPlugin plugin, UUID player, String phrase) {
        Settings settings = plugin.service().settings();
        if (!settings.keywordsEnabled) return new Reply(false, "feature-off");
        boolean added = plugin.profiles().get(player).addKeyword(phrase, settings.keywordLimit);
        return new Reply(added, added ? "keyword-added" : "keyword-invalid", "limit", settings.keywordLimit);
    }

    /** Internal, not API. */
    public static Reply remove(ChatPlugin plugin, UUID player, String phrase) {
        boolean removed = plugin.profiles().get(player).removeKeyword(phrase);
        return new Reply(removed, removed ? "keyword-removed" : "keyword-missing");
    }

    /** Internal, not API. */
    public static Reply state(ChatPlugin plugin, UUID player, boolean enabled) {
        plugin.profiles().get(player).keywordAlerts(enabled);
        return new Reply(true, enabled ? "keywords-active" : "keywords-paused");
    }

    /** Internal, not API. */
    public static Reply test(ChatPlugin plugin, UUID player, String message) {
        Settings settings = plugin.service().settings();
        if (!settings.keywordsEnabled) return new Reply(false, "feature-off");
        String keyword = KeywordAlerts.match(message == null ? "" : message, plugin.profiles().get(player).keywords(), settings.keywordLimit);
        return keyword == null ? new Reply(true, "keyword-test-miss") : new Reply(true, "keyword-test-hit", "keyword", keyword);
    }
}
