package at.esoren.vystormchat.ui;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.alerts.Keywords;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.history.ChatHistory;

import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import static at.esoren.vystormchat.ui.ChatPanel.*;

/** Loaded only after the Core capability guard. Snapshots and actions reuse the existing chat services. Server thread only for Bukkit operations. Snapshot reads may run on any thread. Internal, not API. */
public final class ChatPanels {
    static final List<String> NAMES = List.of("chat", "ignored", "moderation", "mutes", "reports", "report", "showcase", "keywords", "history");
    private final ChatPlugin plugin;
    private final Panels panels;
    private final Map<String, ChatPanel> screens = new HashMap<>();
    private final Map<UUID, Map<String, String>> arguments = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, String> historyChannel = new java.util.concurrent.ConcurrentHashMap<>();
    private final ChatPanelData views;

    ChatPanels(ChatPlugin plugin) { this(plugin, plugin.core().gui().panels().of(plugin.owner())); }
    ChatPanels(ChatPlugin plugin, Panels panels) {
        this.plugin = plugin;
        this.panels = panels;
        for (String name : NAMES) screens.put(name, new ChatPanel(plugin.core().compat().platform()));
        this.views = new ChatPanelData(plugin, historyChannel);
    }

    void register() {
        List<String> registered = new ArrayList<>();
        try {
            for (String name : NAMES) {
                PanelSpec.Builder spec = PanelSpec.builder(plugin.lang().ref(titleKey(name)))
                        .dialogFallback(true)
                        .access(p -> allowed(p, name))
                        .render(ctx -> screens.get(name).render(ctx, data(ctx.player(), name, ctx.arg()), actions(name)))
                        .fallback(p -> fallback(p, name));
                if (name.equals("chat")) spec.menu(MenuCategory.COMMUNITY, Material.WRITABLE_BOOK, plugin.lang().ref("vmenu-chat-desc"));
                registered.add(name);
                panels.register(name, spec.build());
            }
        } catch (RuntimeException failure) {
            for (String name : registered) {
                try { panels.unregister(name); } catch (RuntimeException ignored) { }
            }
            throw failure;
        }
    }

    /** Internal, not API. */
    public boolean open(Player player, String name, String arg) {
        if (!NAMES.contains(name)) return false;
        Settings.Feature feature = feature(name);
        if (feature != null && plugin.refuse(player, feature)) return true;
        if (!allowed(player, name)) { plugin.lang().send(player, "no-permission"); return true; }
        arguments.computeIfAbsent(player.getUniqueId(), id -> java.util.Collections.synchronizedMap(new HashMap<>())).put(name, arg);
        if (name.equals("reports")) screens.get(name).page(player.getUniqueId(), page(arg));
        // A new case/snapshot starts at its first page; selection cannot bleed into another case.
        if (name.equals("report") || name.equals("showcase")) screens.get(name).forget(player.getUniqueId());
        if (name.equals("report")) screens.get(name).page(player.getUniqueId(), casePage(arg));
        try { return panels.open(player, name, arg) != PanelOpenResult.NONE; }
        catch (RuntimeException failure) {
            plugin.getLogger().log(Level.FINE, "Could not open chat panel " + name + "; using chest", failure);
            return false;
        }
    }

    /** Internal, not API. */
    public void forget(UUID player) { historyChannel.remove(player); arguments.remove(player); screens.values().forEach(screen -> screen.forget(player)); }
    /** Internal, not API. */
    public void close() {
        arguments.clear();
        try { plugin.core().gui().panels().release(plugin.owner()); } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.FINE, "Could not release chat panels", failure);
        }
    }

    boolean allowed(Player p, String screen) {
        if (!plugin.isEnabled() || !p.isOnline()) return false;
        return switch (screen) {
            case "ignored" -> p.hasPermission("vystormchat.ignore");
            case "mutes" -> p.hasPermission("vystormchat.mute");
            case "moderation" -> p.hasPermission("vystormchat.moderate");
            case "reports", "report" -> p.hasPermission("vystormchat.use") && p.hasPermission("vystormchat.moderate");
            case "keywords" -> p.hasPermission("vystormchat.use") && p.hasPermission("vystormchat.keywords");
            case "showcase" -> true; // A shared, read-only inventory link has no additional permission.
            default -> p.hasPermission("vystormchat.use");
        };
    }

    private void fallback(Player p, String name) {
        if (!allowed(p, name)) return;
        Settings.Feature feature = feature(name);
        if (feature != null && plugin.refuse(p, feature)) return;
        String arg = arguments.getOrDefault(p.getUniqueId(), Map.of()).getOrDefault(name, "");
        switch (name) {
            case "chat" -> plugin.menu().openChest(p);
            case "ignored" -> plugin.menu().ignoredChest(p);
            case "moderation" -> plugin.menu().moderationChest(p);
            case "mutes" -> plugin.menu().mutesChest(p, "moderation".equals(arg), 0);
            case "reports" -> plugin.reports().listChest(p, page(arg));
            case "report" -> { if (caseId(arg) != null) plugin.reports().detailChest(p, caseId(arg), casePage(arg)); }
            case "showcase" -> { if (uuid(arg) != null) plugin.showcase().openChest(p, uuid(arg)); }
            case "keywords" -> plugin.menu().keywordsChest(p);
            case "history" -> { /* nothing extra without the screen: the normal chat stays */ }
            default -> { }
        }
    }

    Actions actions(String screen) {
        return new Actions() {
            public boolean allowed(Player p) { return ChatPanels.this.allowed(p, screen); }
            public Result run(Player p, String rawAction, String target, Object value) {
                String action = rawAction.startsWith("history-channel") ? "history-channel" : rawAction;
                if (!allowed(p)) return error(p, "no-permission");
                if (off(feature(screen)) || off(actionFeature(action))) return error(p, "feature-off");
                return act(p, action, target, value);
            }
        };
    }

    /** The feature switch (config.yml) a whole screen belongs to, or null. */
    private static Settings.Feature feature(String screen) {
        return switch (screen) {
            case "ignored" -> Settings.Feature.IGNORE;
            case "mutes" -> Settings.Feature.MUTES;
            case "reports", "report" -> Settings.Feature.REPORTS;
            case "chat", "moderation" -> Settings.Feature.CHAT_MENU;
            case "showcase" -> Settings.Feature.SHOWCASE;
            case "keywords" -> Settings.Feature.KEYWORDS;
            case "history" -> Settings.Feature.CHAT_HISTORY;
            default -> null;
        };
    }

    /** The feature switch one action belongs to, or null. */
    private static Settings.Feature actionFeature(String action) {
        return switch (action) {
            case "announcements" -> Settings.Feature.ANNOUNCEMENTS;
            case "message", "reply", "replylock" -> Settings.Feature.PRIVATE_MESSAGES;
            case "ignored", "unignore", "add-ignore" -> Settings.Feature.IGNORE;
            case "mutes", "unmute", "mute-player", "case-mute", "case-unmute" -> Settings.Feature.MUTES;
            case "reports", "submit", "case", "note", "status" -> Settings.Feature.REPORTS;
            case "listen" -> Settings.Feature.CHANNEL_CHOICE;
            case "spy" -> Settings.Feature.SOCIAL_SPY;
            case "clear" -> Settings.Feature.CLEAR_CHAT;
            case "slow" -> Settings.Feature.SLOW_MODE;
            case "settings" -> Settings.Feature.CHAT_MENU;
            case "emojis" -> Settings.Feature.EMOJIS;
            case "keywords", "keyword-add", "keyword-remove", "keyword-alerts", "keyword-test" -> Settings.Feature.KEYWORDS;
            case "history", "history-channel", "history-write" -> Settings.Feature.CHAT_HISTORY;
            default -> null;
        };
    }

    private boolean off(Settings.Feature feature) { return views.off(feature); }

    private boolean permission(Player p, String permission) { return views.permission(p, permission); }
    private Result error(Player p, String key) { return Result.error(views.text(p, key)); }

    private Result act(Player p, String action, String target, Object value) {
        switch (action) {
            case "focus", "listen", "send-once" -> {
                Channel channel = plugin.service().settings().channel(target);
                if (channel == null || !views.visible(p, channel)) return error(p, "panel.stale");
                if (action.equals("send-once")) {
                    if (!channel.writable(p::hasPermission)) return error(p, "no-permission");
                    plugin.menu().sendOnce(p, channel);
                } else if (action.equals("focus")) {
                    if (!channel.writable(p::hasPermission)) return error(p, "no-permission");
                    plugin.focus(p, channel);
                } else {
                    if (!channel.readable(p::hasPermission) || !channel.leavable() || !(value instanceof Boolean on)) return error(p, "no-permission");
                    plugin.listen(p, channel, on);
                }
            }
            case "spy" -> {
                if (!permission(p, "spy") || !(value instanceof Boolean on)) return error(p, "no-permission");
                if (plugin.profiles().get(p.getUniqueId()).spy() != on) plugin.toggleSpy(p);
            }
            case "unignore" -> {
                if (!permission(p, "ignore")) return error(p, "no-permission");
                UUID id = uuid(target);
                if (id == null || !plugin.profiles().get(p.getUniqueId()).ignores(id)) return error(p, "panel.stale");
                plugin.setIgnore(p, Bukkit.getOfflinePlayer(id), false);
            }
            case "clear" -> {
                if (!permission(p, "moderate") || !permission(p, "clearchat")) return error(p, "no-permission");
                plugin.clearChat(p);
            }
            case "slow" -> {
                if (!permission(p, "moderate") || !permission(p, "slowmode")) return error(p, "no-permission");
                if (!(value instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() < 0
                        || n.doubleValue() > 3600 || n.doubleValue() != n.intValue()) return error(p, "panel.stale");
                plugin.slowMode(p, null, n.intValue());
            }
            case "unmute" -> {
                if (!permission(p, "mute")) return error(p, "no-permission");
                UUID id = uuid(target);
                if (id == null || plugin.mutes().active(id, System.currentTimeMillis()) == null) return error(p, "panel.stale");
                plugin.unmute(p, Bukkit.getOfflinePlayer(id));
                if (plugin.mutes().active(id, System.currentTimeMillis()) != null) return error(p, "reports.result-unavailable");
            }
            case "message" -> {
                if (!permission(p, "msg")) return error(p, "no-permission");
                plugin.menu().messageDialog(p, "");
            }
            case "reply", "replylock" -> {
                if (!permission(p, "msg")) return error(p, "no-permission");
                UUID shown = uuid(target);
                if (shown == null) return error(p, "panel.stale");
                if (action.equals("reply")) plugin.menu().replyDialog(p, shown);
                else if (value instanceof Boolean lock) plugin.menu().lockReply(p, shown, lock);
                else return error(p, "panel.stale");
            }
            case "history" -> {
                if (!plugin.openPanel(p, "history", "")) return error(p, "history.unavailable");
            }
            case "history-channel" -> {
                if (!views.historyChoices(p).contains(target)) return error(p, "panel.stale");
                historyChannel.put(p.getUniqueId(), target);
                screens.get("history").forget(p.getUniqueId());
            }
            case "history-write" -> {
                if (!permission(p, "use") || !views.historyChoices(p).contains(target)) return error(p, "panel.stale");
                if (ChatHistory.PM.equals(target)) {
                    UUID partner = plugin.messages().partner(p.getUniqueId());
                    if (partner != null && !off(Settings.Feature.PRIVATE_MESSAGES)) plugin.menu().replyDialog(p, partner);
                    else plugin.menu().messageDialog(p, "");
                } else {
                    Channel channel = plugin.service().settings().channel(target);
                    if (channel == null || !channel.writable(p::hasPermission)) return error(p, "no-permission");
                    plugin.menu().sendOnce(p, channel, () -> plugin.openPanel(p, "history", ""));
                }
            }
            case "hub" -> p.performCommand("vmenu");
            case "close" -> p.closeInventory();
            case "announcements" -> {
                if (!permission(p, "announce")) return error(p, "no-permission");
                plugin.announcements().open(p);
            }
            case "add-ignore" -> {
                if (!permission(p, "ignore")) return error(p, "no-permission");
                plugin.menu().ignoreDialog(p);
            }
            case "mute-player" -> {
                if (!permission(p, "mute")) return error(p, "no-permission");
                plugin.menu().muteDialog(p, "");
            }
            case "submit" -> {
                if (!permission(p, "use")) return error(p, "no-permission");
                plugin.reports().reportDialog(p);
            }
            case "case", "note", "status", "case-mute", "case-unmute" -> {
                if (!permission(p, "use") || !permission(p, "moderate")) return error(p, "no-permission");
                UUID id = uuid(target);
                if (id == null || plugin.reports().store().get(id) == null) return error(p, "reports.result-missing");
                switch (action) {
                    case "case" -> plugin.reports().detail(p, id, 0);
                    case "note", "status" -> plugin.reports().edit(p, id, action, 0);
                    case "case-mute" -> {
                        if (!permission(p, "mute")) return error(p, "no-permission");
                        plugin.reports().muteDialog(p, id);
                    }
                    case "case-unmute" -> {
                        if (!permission(p, "mute")) return error(p, "no-permission");
                        if (plugin.mutes().active(plugin.reports().store().get(id).target(), System.currentTimeMillis()) == null) return error(p, "panel.stale");
                        plugin.reports().confirmAction(p, id, 0, true);
                    }
                    default -> { }
                }
            }
            case "settings" -> {
                if (!permission(p, "use")) return error(p, "no-permission");
                plugin.openSettings(p);
            }
            case "emojis" -> {
                // the same list as /vchat emojis, in chat after the screen closed
                if (!views.emojis(p)) return error(p, "emojis-off");
                StringBuilder list = new StringBuilder();
                plugin.service().settings().emojis.forEach((code, symbol) -> list.append(list.isEmpty() ? "" : "  ").append(":").append(code).append(": ").append(symbol));
                plugin.lang().send(p, "emojis-list", "list", list.toString());
            }
            case "inventory-view" -> {
                UUID id = uuid(target);
                if (id == null || plugin.showcase().stored(id) == null) return error(p, "showcase-expired");
                plugin.showcase().openChest(p, id);
            }
            case "keyword-add", "keyword-remove", "keyword-alerts", "keyword-test" -> {
                if (!permission(p, "keywords")) return error(p, "no-permission");
                UUID id = p.getUniqueId();
                Keywords.Reply reply = switch (action) {
                    case "keyword-add" -> Keywords.add(plugin, id, value instanceof String text ? text : "");
                    case "keyword-remove" -> Keywords.remove(plugin, id, target);
                    case "keyword-alerts" -> value instanceof Boolean on ? Keywords.state(plugin, id, on) : null;
                    default -> Keywords.test(plugin, id, value instanceof String text ? text : "");
                };
                if (reply == null) return error(p, "panel.stale");
                String message = views.text(p, reply.key(), reply.placeholders());
                return reply.ok() ? Result.ok(message) : Result.error(message);
            }
            case "chat", "ignored", "moderation", "mutes", "reports", "keywords" -> {
                if (!allowed(p, action)) return error(p, "no-permission");
                switch (action) {
                    case "chat" -> plugin.menu().open(p);
                    case "ignored" -> plugin.menu().ignored(p);
                    case "moderation" -> plugin.menu().moderation(p);
                    case "mutes" -> plugin.menu().mutes(p, true);
                    case "reports" -> plugin.reports().list(p, 0);
                    case "keywords" -> plugin.menu().keywords(p);
                    default -> { }
                }
            }
            default -> { return error(p, "panel.stale"); }
        }
        return Result.ok();
    }

    Data data(Player p, String name, String arg) {
        if (!allowed(p, name)) return views.empty(p, name, "no-permission");
        if (off(feature(name))) return views.empty(p, name, "feature-off");
        return switch (name) {
            case "chat" -> views.chat(p);
            case "ignored" -> views.ignored(p);
            case "moderation" -> views.moderation(p);
            case "mutes" -> views.mutes(p, "moderation".equals(arg));
            case "reports" -> views.reports(p);
            case "report" -> views.report(p, caseId(arg));
            case "showcase" -> views.showcase(p, uuid(arg));
            case "keywords" -> views.keywords(p);
            case "history" -> views.history(p);
            default -> views.empty(p, name, "panel.stale");
        };
    }

    static String titleKey(String name) {
        return switch (name) {
            case "ignored" -> "menu.ignored-title";
            case "moderation" -> "menu.moderation-title";
            case "mutes" -> "menu.mutes-title";
            case "reports", "report" -> "reports.title";
            case "showcase" -> "panel.inventory";
            case "keywords" -> "menu.keywords-title";
            case "history" -> "history.title";
            default -> "menu.title";
        };
    }
    static UUID uuid(String text) { try { return UUID.fromString(text); } catch (IllegalArgumentException | NullPointerException invalid) { return null; } }
    static UUID caseId(String arg) { return uuid(arg == null ? null : arg.split(":", 2)[0]); }
    private static int casePage(String arg) { return arg != null && arg.contains(":") ? page(arg.substring(arg.indexOf(':') + 1)) : 0; }
    private static int page(String text) { try { return Math.max(0, Integer.parseInt(text)); } catch (NumberFormatException invalid) { return 0; } }
}
