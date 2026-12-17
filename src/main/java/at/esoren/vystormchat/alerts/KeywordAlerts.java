package at.esoren.vystormchat.alerts;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.chat.Delivery;
import at.esoren.vystormchat.profile.Profile;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Personal literal phrases; notifications only for normal recipients, never spy copies. Server thread only for Bukkit operations. Snapshot reads may run on any thread. Internal, not API. */
public final class KeywordAlerts {
    /** Internal, not API. */
    public static final int MAX_KEYWORDS = 20, MAX_LENGTH = 48;
    private final Map<UUID, Long> lastAlert = new ConcurrentHashMap<>();

    /** Internal, not API. */
    public static String normalize(String text) { return text == null ? "" : text.strip().replaceAll("\\s+", " "); }

    /** Internal, not API. */
    public static boolean valid(String text) {
        return text.length() >= 2 && text.length() <= MAX_LENGTH && text.codePoints().noneMatch(Character::isISOControl);
    }

    static String match(String text, List<String> keywords, int limit) {
        for (String keyword : keywords.stream().limit(limit).toList()) {
            for (int i = 0; i <= text.length() - keyword.length(); i++)
                if (text.regionMatches(true, i, keyword, 0, keyword.length())) return keyword;
        }
        return null;
    }

    boolean claim(UUID player, long now, long cooldown) {
        boolean[] claimed = {false};
        lastAlert.compute(player, (id, last) -> {
            if (last == null || now - last >= cooldown) { claimed[0] = true; return now; }
            return last;
        });
        return claimed[0];
    }

    /** Internal, not API. */
    public void forget(UUID player) { lastAlert.remove(player); }

    /** Internal, not API. */
    public void after(ChatPlugin plugin, Delivery delivery) {
        if (!plugin.service().settings().keywordsEnabled) return;
        List<UUID> listeners = delivery.listeners();
        if (listeners.isEmpty()) return;
        plugin.tasks().now(() -> {
            Settings current = plugin.service().settings();
            if (!current.keywordsEnabled) return;
            for (UUID id : listeners) {
                Player player = Bukkit.getPlayer(id);
                if (player == null || delivery.mentions(id)) continue;
                Profile profile = plugin.profiles().cached(id);
                // Folia: the alert (message, sound) runs on the listener's own thread
                plugin.tasks().runFor(player, () -> notify(plugin, player, profile, delivery.plain, delivery.sender.getName(), delivery.channel));
            }
        });
    }

    /** Internal, not API. */
    public void notify(ChatPlugin plugin, Player player, Profile profile, String text, String sender, Channel channel) {
        Settings current = plugin.service().settings();
        if (!current.keywordsEnabled) return;
        if (player == null || profile == null || !player.hasPermission("vystormchat.keywords")
                || !profile.keywordAlerts()) return;
        String keyword = match(text, profile.keywords(), current.keywordLimit);
        if (keyword == null || !claim(player.getUniqueId(), System.currentTimeMillis(), current.keywordCooldownMillis)) return;
        plugin.lang().actionBar(player, "keyword-hit", "keyword", keyword,
                "player", sender, "channel", channel.displayName());
        if (profile.keywordSound()) ChatService.play(plugin.core().compat().platform(), player, current.mentionSound, current.mentionVolume, current.mentionPitch);
    }
}
