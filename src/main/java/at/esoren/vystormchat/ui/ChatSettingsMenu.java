package at.esoren.vystormchat.ui;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;

import Vystorm.vystorm_core._uiMethods.settings.Setting;
import Vystorm.vystorm_core._uiMethods.settings.SettingsSection;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

/** Registers chat navigation and per-player settings on the server thread only. Internal, not API. */
public final class ChatSettingsMenu {
    private ChatSettingsMenu() {}

    /** Internal, not API. */
    public static ChatPanels registerMenu(ChatPlugin plugin) {
        try {
            ChatPanels created = new ChatPanels(plugin);
            created.register();
            return created;
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.FINE, "Core panels unavailable; using chest menus", failure);
        }
        try {
            plugin.core().gui().registerMenu(plugin.owner(), "chat", plugin.lang().ref("vmenu-chat"), org.bukkit.Material.WRITABLE_BOOK,
                    player -> !plugin.off(Settings.Feature.CHAT_MENU) && player.hasPermission("vystormchat.use"), plugin.menu()::open,
                    Vystorm.vystorm_core._uiMethods.menu.MenuCategory.COMMUNITY.group(), plugin.lang().ref("vmenu-chat-desc"));
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.FINE, "No Core main menu entry", failure);
        }
        return null;
    }

    /** Internal, not API. */
    public static void registerSettings(ChatPlugin plugin) {
        try {
            var settingsApi = plugin.core().settings();
            // only our own section: the config editor's sections belong to this plugin too and must stay
            if (settingsApi instanceof Vystorm.vystorm_core._uiMethods.settings.SettingsRegistry registry) registry.unregister(plugin.owner(), "chat");
            Settings current = plugin.service().settings();
            if (!current.enabled(Settings.Feature.CHAT)) return;
            List<Setting> list = new ArrayList<>();
            if (current.enabled(Settings.Feature.MENTIONS)) list.add(Setting.toggle("mention-sound", plugin.lang().ref("settings.mention-sound"), plugin.lang().ref("settings.mention-sound-desc"),
                    p -> plugin.profiles().get(p.getUniqueId()).mentionSound(), (p, v) -> { plugin.profiles().get(p.getUniqueId()).mentionSound(v); return null; }));
            if (current.keywordsEnabled) list.add(Setting.toggle("keyword-sound", plugin.lang().ref("settings.keyword-sound"), plugin.lang().ref("settings.keyword-sound-desc"),
                    p -> plugin.profiles().get(p.getUniqueId()).keywordSound(), (p, v) -> { plugin.profiles().get(p.getUniqueId()).keywordSound(v); return null; }));
            if (current.active(Settings.Feature.CHAT_HUD)) list.add(Setting.toggle("chat-hud", plugin.lang().ref("settings.chat-hud"), plugin.lang().ref("settings.chat-hud-desc"),
                    p -> plugin.profiles().get(p.getUniqueId()).hud(), (p, v) -> { plugin.profiles().get(p.getUniqueId()).hud(v); if (!v && plugin.hud() != null) plugin.hud().hide(p); return null; }));
            if (current.mentionsEnabled && current.mentionActionBar) list.add(Setting.toggle("mention-bar", plugin.lang().ref("settings.mention-bar"), plugin.lang().ref("settings.mention-bar-desc"),
                    p -> plugin.profiles().get(p.getUniqueId()).mentionBar(), (p, v) -> { plugin.profiles().get(p.getUniqueId()).mentionBar(v); return null; }));
            if (current.enabled(Settings.Feature.PRIVATE_MESSAGES)) list.add(Setting.toggle("message-sound", plugin.lang().ref("settings.message-sound"), plugin.lang().ref("settings.message-sound-desc"),
                    p -> plugin.profiles().get(p.getUniqueId()).messageSound(), (p, v) -> { plugin.profiles().get(p.getUniqueId()).messageSound(v); return null; }));
            if (plugin.bubbles() != null && plugin.bubbles().enabled()) list.add(Setting.toggle("bubbles", plugin.lang().ref("settings.bubbles"), plugin.lang().ref("settings.bubbles-desc"),
                    p -> plugin.bubbles().wants(p), (p, v) -> { plugin.bubbles().setWants(p, v); return null; }));
            if (current.enabled(Settings.Feature.TIMESTAMPS)) list.add(Setting.toggle("timestamps", plugin.lang().ref("settings.timestamps"), plugin.lang().ref("settings.timestamps-desc"),
                    p -> plugin.profiles().get(p.getUniqueId()).timestamps(), (p, v) -> { plugin.profiles().get(p.getUniqueId()).timestamps(v); return null; }));
            if (current.enabled(Settings.Feature.PRIVATE_MESSAGES)) list.add(Setting.toggle("allow-messages", plugin.lang().ref("settings.allow-messages"), plugin.lang().ref("settings.allow-messages-desc"),
                    p -> plugin.profiles().get(p.getUniqueId()).allowMessages(), (p, v) -> { plugin.profiles().get(p.getUniqueId()).allowMessages(v); return null; }));
            if (current.enabled(Settings.Feature.SOCIAL_SPY)) list.add(Setting.toggle("spy", plugin.lang().ref("settings.spy"), plugin.lang().ref("settings.spy-desc"),
                    p -> plugin.profiles().get(p.getUniqueId()).spy(), (p, v) -> { plugin.profiles().get(p.getUniqueId()).spy(v); return null; }).permission("vystormchat.spy"));
            for (Channel channel : plugin.service().settings().channels.values()) {
                if (!channel.leavable() || list.size() >= 47 || !current.enabled(Settings.Feature.CHANNEL_CHOICE)) continue;
                // shipped channels have translated labels, own channels show their display name
                String label = plugin.lang().has("settings.show." + channel.id()) ? plugin.lang().ref("settings.show." + channel.id()) : channel.displayName();
                Setting toggle = Setting.toggle("show-" + channel.id(), label,
                        plugin.lang().ref("settings.show-channel-desc"),
                        p -> plugin.profiles().get(p.getUniqueId()).listening(channel),
                        (p, v) -> { plugin.listen(p, channel, v); return null; });
                list.add(channel.readPermission().isEmpty() ? toggle : toggle.permission(channel.readPermission()));
            }
            settingsApi.register(plugin.owner(), SettingsSection.player("chat", plugin.lang().ref("settings.title"), plugin.lang().ref("settings.desc"), list));
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.WARNING, "Could not register the chat settings in /vsettings", failure);
        }
    }
}
