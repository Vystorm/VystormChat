package at.esoren.vystormchat.config;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;

import Vystorm.vystorm_core.lang.Lang;

/** Declares the config editor and feature switches on the server thread only. Internal, not API. */
public final class ConfigRegistration {
    private ConfigRegistration() {}

    /** Every switch in /vadmin features with its one-line description in the admin's language. Internal, not API. */
    public static void declareSwitches(Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface config, org.bukkit.plugin.Plugin plugin, Lang lang) {
        for (Settings.Feature feature : Settings.Feature.values()) {
            config.feature(plugin, feature.path, lang.ref(feature.label()), lang.ref(feature.description()));
            if (feature.needsRestart()) config.activation(plugin, feature.path, Vystorm.vystorm_core._uiMethods.settings.SettingPolicy.Activation.RESTART);
        }
        // the Discord rows of /vadmin config that are no switches (webhook URLs and the token are secrets: never listed)
        for (String[] row : DISCORD_ROWS) config.label(plugin, row[0], lang.ref("discord.config." + row[1]), lang.ref("discord.config." + row[1] + "-desc"));
        config.range(plugin, "discord.queue-size", 10, 5000, 10);
    }

    /** config.yml path, language key below discord.config. Internal, not API. */
    public static final String[][] DISCORD_ROWS = {
            {"discord.avatar", "avatar"}, {"discord.webhook-name", "webhook-name"}, {"discord.queue-size", "queue-size"},
            {"discord.blocked-users", "blocked-users"}, {"discord.bot.format", "format"}, {"discord.invite.link", "invite-link"}};

    /** Internal, not API. */
    public static void registerConfigEditor(ChatPlugin plugin) {
        plugin.core().settings().config().register(plugin.owner(), "config.yml", plugin::reload);
        // secret by name in Core's editor already (token, webhook); hidden as well so no Core version ever shows them
        plugin.core().settings().config().hidden(plugin.owner(), "discord.bot-token");
    }
}
