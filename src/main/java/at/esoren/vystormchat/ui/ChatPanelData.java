package at.esoren.vystormchat.ui;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.history.ChatHistory;
import at.esoren.vystormchat.history.ChatHud;
import at.esoren.vystormchat.integrations.Money;
import at.esoren.vystormchat.messaging.PrivateMessages;
import at.esoren.vystormchat.moderation.internal.Durations;
import at.esoren.vystormchat.moderation.storage.MuteStore;
import at.esoren.vystormchat.moderation.storage.ReportStore;
import at.esoren.vystormchat.profile.PlayerState;
import at.esoren.vystormchat.profile.Profile;
import at.esoren.vystormchat.showcase.Showcase;

import Vystorm.vystorm_core.panel.Ui;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import static at.esoren.vystormchat.ui.ChatPanel.*;
import static at.esoren.vystormchat.ui.ChatPanels.titleKey;

/**
 * Builds the screen data (rows, fields, buttons) of the chat panels from the chat services. Server thread only
 * for Bukkit operations; snapshot reads may run on any thread. Internal, not API.
 */
final class ChatPanelData {
    private final ChatPlugin plugin;
    private final Map<UUID, String> historyChannel;

    ChatPanelData(ChatPlugin plugin, Map<UUID, String> historyChannel) {
        this.plugin = plugin;
        this.historyChannel = historyChannel;
    }

    Data chat(Player p) {
        Profile profile = plugin.profiles().get(p.getUniqueId());
        List<Row> rows = new ArrayList<>();
        for (Channel c : plugin.service().settings().channels.values()) {
            if (!visible(p, c)) continue;
            boolean focused = c.equals(plugin.focus(p));
            String state = focused ? "focus" : !c.readable(p::hasPermission) ? "write-only" : profile.listening(c) ? "listening" : c.autoJoin() ? "hidden" : "not-joined";
            List<Field> fields = new ArrayList<>();
            fields.add(new Field(text(p, "panel.audience"), text(p, "menu.scope-" + c.scope().name().toLowerCase(Locale.ROOT), "radius", c.radius())));
            if (!c.quickPrefix().isEmpty()) fields.add(new Field(text(p, "panel.shortcut"), c.quickPrefix()));
            fields.add(new Field(text(p, "panel.command"), plugin.shortcut(c)));
            if (plugin.discord() != null && plugin.discord().outbound(c)) fields.add(new Field("Discord", "→ Discord"));
            Money economy = plugin.hooks().money();
            double price = plugin.service().cost(c, p, economy);
            if (price > 0) fields.add(new Field(text(p, "panel.cost"), economy.format(price)));
            int slow = plugin.service().slowMode(c.id());
            if (slow > 0) fields.add(new Field(text(p, "panel.slow"), Durations.format(slow * 1000L)));
            List<Control> controls = new ArrayList<>();
            // "Write here" (switch the channel) is the main action; "Send once" follows
            if (!focused && c.writable(p::hasPermission)) controls.add(button(p, "focus", "panel.focus", Material.FEATHER, c.id(), false));
            if (c.writable(p::hasPermission)) controls.add(button(p, "send-once", "send-once", Material.WRITABLE_BOOK, c.id(), true));
            if (c.readable(p::hasPermission) && c.leavable() && !off(Settings.Feature.CHANNEL_CHOICE)) controls.add(new Control("listen", text(p, "panel.listen"), Material.OAK_SIGN, c.id(), Kind.TOGGLE, profile.listening(c), false, null));
            Material icon = Material.matchMaterial(c.icon());
            rows.add(new Row(c.id(), c.label(plugin.lang(), plugin.lang().language(p)), text(p, "menu.state-" + state), Ui.item(icon == null ? Material.OAK_SIGN : icon), fields, controls));
        }
        List<Control> controls = new ArrayList<>(), footer = new ArrayList<>();
        if (permission(p, "msg") && !off(Settings.Feature.PRIVATE_MESSAGES)) {
            controls.add(button(p, "message", "menu.message", Material.WRITABLE_BOOK, "", true));
            UUID partner = plugin.messages().partner(p.getUniqueId());
            if (partner != null) {
                String name = partner.equals(PrivateMessages.CONSOLE) ? text(p, "panel.console") : ChatMenu.name(partner);
                controls.add(new Control("reply", text(p, "menu.reply", "player", name), Material.FEATHER, partner.toString(), Kind.BUTTON, null, true, null));
                boolean locked = plugin.messages().locked(p.getUniqueId());
                controls.add(new Control("replylock", text(p, locked ? "reply-locked" : "reply-unlocked", "player", name),
                        Material.TRIPWIRE_HOOK, partner.toString(), Kind.TOGGLE, locked, false, null));
            }
        }
        // player actions first, staff tools (announcements, social spy) last
        controls.add(button(p, "settings", "menu.settings", Material.COMPARATOR, "", true));
        if (emojis(p)) controls.add(button(p, "emojis", "panel.emojis", Material.SUNFLOWER, "", true));
        if (!off(Settings.Feature.REPORTS)) controls.add(button(p, "submit", "reports.submit", Material.WRITABLE_BOOK, "", true));
        if (permission(p, "announce") && !off(Settings.Feature.ANNOUNCEMENTS)) controls.add(button(p, "announcements", "announce.title", Material.BELL, "", true));
        if (permission(p, "spy") && !off(Settings.Feature.SOCIAL_SPY)) controls.add(new Control("spy", text(p, "settings.spy"), Material.ENDER_EYE, "", Kind.TOGGLE, profile.spy(), false, null));
        if (!off(Settings.Feature.CHAT_HISTORY)) footer.add(button(p, "history", "history.open", Material.BOOKSHELF, "", true));
        if (permission(p, "ignore") && !off(Settings.Feature.IGNORE)) footer.add(button(p, "ignored", "menu.ignored-title", Material.STRUCTURE_VOID, "", true));
        if (permission(p, "keywords") && !off(Settings.Feature.KEYWORDS)) footer.add(button(p, "keywords", "panel.keywords", Material.NAME_TAG, "", true));
        if (permission(p, "moderate")) footer.add(button(p, "moderation", "menu.moderation-title", Material.IRON_BARS, "", true));
        // no subtitle: the tabs already name channels and personal tools
        return new Data(text(p, "menu.title"), "", Material.WRITABLE_BOOK, true, rows, List.of(), controls, footer, true);
    }

    /** True when the emoji list (/vchat emojis) has something to show this player. */
    boolean emojis(Player p) {
        Settings settings = plugin.service().settings();
        return !off(Settings.Feature.EMOJIS) && settings.emojisEnabled && !settings.emojis.isEmpty() && permission(p, "emoji");
    }

    /** Ids the history screen can show for this player: readable channels, and the private tab when messages are on. */
    List<String> historyChoices(Player p) {
        List<String> ids = new ArrayList<>();
        for (Channel channel : ChatHud.channels(plugin, p)) ids.add(channel.id());
        if (permission(p, "msg") && !off(Settings.Feature.PRIVATE_MESSAGES)) ids.add(ChatHistory.PM);
        return ids;
    }

    Data history(Player p) {
        UUID id = p.getUniqueId();
        ChatHistory store = plugin.history();
        List<String> choices = historyChoices(p);
        if (store == null || choices.isEmpty()) return empty(p, "history", "panel.empty");
        String language = plugin.lang().language(p);
        String chosen = historyChannel.get(id);
        if (chosen == null || !choices.contains(chosen)) {
            Channel focus = plugin.focus(p);
            chosen = focus != null && choices.contains(focus.id()) ? focus.id() : choices.getFirst();
            historyChannel.put(id, chosen);
        }
        store.markRead(id, chosen);
        List<Row> rows = new ArrayList<>();
        java.util.Set<String> keys = new java.util.HashSet<>();
        java.time.format.DateTimeFormatter clock = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withZone(java.time.ZoneId.systemDefault());
        for (ChatHistory.Entry entry : store.channel(id, chosen, store.size())) {
            // keys come from time and text, never the position: new lines must not move the selection
            String key = "m" + Long.toHexString(entry.time()) + Integer.toHexString((entry.name() + entry.text()).hashCode());
            while (!keys.add(key)) key += "x";
            String at = clock.format(Instant.ofEpochMilli(entry.time()));
            String who = entry.pm() && entry.own() ? "→ " + entry.name() : entry.name();
            String title = (entry.mention() ? "@ " : "") + who + ": " + entry.text();
            Material icon = entry.mention() ? Material.BELL : entry.own() ? Material.FEATHER : Material.PAPER;
            rows.add(new Row(key, title.length() > 80 ? title.substring(0, 79) + "…" : title, at, Ui.item(icon),
                    // channel = the open tab, time = the badge: only sender and the full (untruncated) text remain
                    List.of(new Field(text(p, "history.from"), who), new Field(text(p, "history.message"), entry.text())), List.of()));
        }
        List<Control> controls = new ArrayList<>(), tabsBar = new ArrayList<>();
        for (String choice : choices) {
            int unread = store.unread(id, choice);
            String label = (choice.equals(chosen) ? "» " : "") + label(p, choice, language) + (unread > 0 ? " (" + unread + ")" : "");
            Channel channel = plugin.service().settings().channel(choice);
            Material icon = ChatHistory.PM.equals(choice) ? Material.WRITABLE_BOOK : channel == null ? Material.OAK_SIGN
                    : Objects.requireNonNullElse(Material.matchMaterial(channel.icon()), Material.OAK_SIGN);
            tabsBar.add(new Control(ChatHistory.PM.equals(choice) ? "history-channel-pm" : "history-channel-c-" + choice,
                    label.startsWith("» ") ? label.substring(2) : label, icon, choice, Kind.BUTTON, null, false, null));
        }
        boolean writable = ChatHistory.PM.equals(chosen) || plugin.service().settings().channel(chosen) != null
                && plugin.service().settings().channel(chosen).writable(p::hasPermission);
        List<Control> footer = new ArrayList<>();
        if (writable) footer.add(new Control("history-write", text(p, "history.write"), Material.FEATHER, chosen, Kind.BUTTON, null, true, null));
        footer.add(back(p, "chat"));
        return new Data(text(p, "history.title"), "", Material.BOOKSHELF, true, rows, List.of(),
                controls, footer, false, tabsBar, chosen);
    }

    String label(Player p, String id, String language) {
        if (ChatHistory.PM.equals(id)) return text(p, "history.private");
        Channel channel = plugin.service().settings().channel(id);
        return channel == null ? id : channel.label(plugin.lang(), language);
    }

    boolean visible(Player p, Channel c) {
        if (!c.readable(p::hasPermission) && !c.writable(p::hasPermission)) return false;
        PlayerState state = plugin.states().get(p.getUniqueId());
        return !c.scope().group() || state != null && state.groupOf(c.scope()) != null;
    }

    Data ignored(Player p) {
        List<Row> rows = plugin.profiles().get(p.getUniqueId()).ignored.stream().sorted().map(id -> {
            String name = ChatMenu.name(id);
            Control remove = new Control("unignore", text(p, "player-menu.unignore", "player", name), Material.LIME_DYE, id.toString(), Kind.BUTTON, null, false, null);
            return new Row(id.toString(), name, "", Ui.item(Material.PLAYER_HEAD), List.of(), List.of(remove));
        }).toList();
        return new Data(text(p, "menu.ignored-title"), "", Material.STRUCTURE_VOID, true, rows, List.of(),
                List.of(button(p, "add-ignore", "menu.ignore-add", Material.NAME_TAG, "", true)), List.of(back(p, "chat")), false);
    }

    Data moderation(Player p) {
        List<Control> controls = new ArrayList<>(), footer = new ArrayList<>();
        // most used first: mute a player, then slow mode; clearing the whole chat (destructive) last
        if (permission(p, "mute") && !off(Settings.Feature.MUTES)) {
            footer.add(button(p, "mutes", "menu.mutes-title", Material.PAPER, "", true));
            controls.add(button(p, "mute-player", "menu.mute-player", Material.LEAD, "", true));
        }
        if (permission(p, "slowmode") && !off(Settings.Feature.SLOW_MODE)) controls.add(new Control("slow", text(p, "panel.slow-seconds"), Material.CLOCK, "", Kind.NUMBER, plugin.service().slowMode(null), false, null));
        if (permission(p, "clearchat") && !off(Settings.Feature.CLEAR_CHAT)) controls.add(new Control("clear", text(p, "menu.clear"), Material.SPONGE, "", Kind.BUTTON, null, false, text(p, "dialog.clear-question")));
        if (permission(p, "use") && !off(Settings.Feature.REPORTS)) footer.add(button(p, "reports", "reports.title", Material.WRITABLE_BOOK, "", true));
        footer.add(back(p, "chat"));
        return new Data(text(p, "menu.moderation-title"), "", Material.IRON_BARS, false, List.of(), List.of(), controls, footer, false);
    }

    Data mutes(Player p, boolean fromModeration) {
        long now = System.currentTimeMillis();
        List<Row> rows = plugin.mutes().list(now).stream().map(m -> new Row(m.player().toString(), m.name(),
                m.permanent() ? text(p, "permanent") : Durations.format(m.remaining(now)), Ui.item(Material.PLAYER_HEAD),
                List.of(new Field(text(p, "dialog.mute-reason"), m.reason().isBlank() ? text(p, "reports.none") : m.reason()), new Field(text(p, "panel.by"), m.by())),
                List.of(new Control("unmute", text(p, "dialog.unmute-title"), Material.SHEARS, m.player().toString(), Kind.BUTTON, null, false, text(p, "dialog.unmute-question"))))).toList();
        return new Data(text(p, "menu.mutes-title"), "", Material.PAPER, true, rows, List.of(),
                List.of(button(p, "mute-player", "menu.mute-player", Material.LEAD, "", true)), List.of(fromModeration ? back(p, "moderation") : button(p, "close", "chat-close", Material.BARRIER, "", true)), false);
    }

    Data keywords(Player p) {
        Profile profile = plugin.profiles().get(p.getUniqueId());
        List<Row> rows = new ArrayList<>();
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (String keyword : profile.keywords()) {
            // Row keys come from the phrase, never its position; removing goes by the phrase itself.
            String key = "k" + Integer.toHexString(keyword.toLowerCase(Locale.ROOT).hashCode());
            while (!keys.add(key)) key += "x";
            Control remove = new Control("keyword-remove", text(p, "panel.keyword-remove"), Material.BARRIER, keyword, Kind.BUTTON, null, false, null);
            rows.add(new Row(key, keyword, "", Ui.item(Material.NAME_TAG), List.of(), List.of(remove)));
        }
        List<Field> fields = List.of(new Field(text(p, "panel.keyword-count"), profile.keywords().size() + "/" + plugin.service().settings().keywordLimit));
        List<Control> controls = List.of(
                new Control("keyword-add", text(p, "panel.keyword-add"), Material.NAME_TAG, "", Kind.FORM, text(p, "panel.keyword-phrase"), false, null),
                new Control("keyword-alerts", text(p, "panel.keyword-alerts"), Material.BELL, "", Kind.TOGGLE, profile.keywordAlerts(), false, null),
                new Control("keyword-test", text(p, "panel.keyword-test"), Material.SPYGLASS, "", Kind.FORM, text(p, "panel.keyword-sample"), false, null));
        return new Data(text(p, "menu.keywords-title"), text(p, "panel.keywords-desc"), Material.NAME_TAG, true, rows, fields, controls, List.of(back(p, "chat")), false);
    }

    String status(Player p, ReportStore.Report r) {
        if (r.open(System.currentTimeMillis()) && r.lastActivity() + ReportStore.RETENTION - System.currentTimeMillis() < 7L * 24 * 3600_000)
            return text(p, "report-expiry", "time", Durations.format(r.lastActivity() + ReportStore.RETENTION - System.currentTimeMillis()));
        return text(p, "reports." + (r.open(System.currentTimeMillis()) ? "open" : r.closed() ? "closed" : "expired"));
    }

    List<Field> reportFields(Player p, ReportStore.Report r) {
        return List.of(new Field(text(p, "panel.case-id"), r.id().toString()),
                new Field(text(p, "panel.reporter"), r.reporterName()), new Field(text(p, "panel.created"), Instant.ofEpochMilli(r.created()).toString()),
                new Field(text(p, "dialog.mute-reason"), r.reason()));
    }

    Data reports(Player p) {
        if (plugin.reports().store().unavailable()) return empty(p, "reports", "reports.result-unavailable");
        List<Row> rows = plugin.reports().store().list(System.currentTimeMillis()).stream().map(r -> new Row(r.id().toString(), r.targetName(), status(p, r),
                Ui.item(Material.WRITABLE_BOOK), reportFields(p, r), List.of(button(p, "case", "panel.open-case", Material.BOOK, r.id().toString(), true)))).toList();
        return new Data(text(p, "reports.title"), "", Material.WRITABLE_BOOK, true, rows, List.of(), List.of(), List.of(back(p, "moderation")), false);
    }

    Data report(Player p, UUID id) {
        ReportStore.Report r = id == null ? null : plugin.reports().store().get(id);
        if (r == null) return empty(p, "report", "reports.result-missing");
        List<Field> fields = new ArrayList<>(reportFields(p, r));
        fields.add(new Field(text(p, "panel.state"), status(p, r)));
        MuteStore.Mute mute = plugin.mutes().active(r.target(), System.currentTimeMillis());
        fields.add(new Field(text(p, "panel.muted"), mute == null ? text(p, "reports.none") : mute.permanent() ? text(p, "permanent") : Durations.format(mute.remaining(System.currentTimeMillis()))));
        List<Row> rows = new ArrayList<>();
        var timeline = plugin.mutes().timeline(r);
        for (int i = timeline.size() - 1; i >= 0; i--) {
            ReportStore.Entry e = timeline.get(i);
            rows.add(new Row("event-" + i, text(p, "reports.event-" + e.kind()), Instant.ofEpochMilli(e.at()).toString(), Ui.item(Material.BOOK),
                    List.of(new Field(text(p, "panel.by"), ChatMenu.name(e.actor())), new Field(text(p, "panel.note"), e.text())), List.of()));
        }
        List<Control> controls = new ArrayList<>();
        // resolving (or reopening) the case is the main action
        controls.add(button(p, "status", !r.open(System.currentTimeMillis()) ? "reports.reopen" : "reports.resolve", Material.EMERALD, id.toString(), true));
        controls.add(button(p, "note", "reports.note", Material.FEATHER, id.toString(), true));
        if (permission(p, "mute") && !off(Settings.Feature.MUTES)) {
            controls.add(button(p, "case-mute", "reports.mute", Material.LEAD, id.toString(), true));
            if (mute != null) controls.add(button(p, "case-unmute", "reports.unmute", Material.SHEARS, id.toString(), true));
        }
        return new Data(text(p, "reports.case", "player", r.targetName()), text(p, "panel.history"), Material.BOOK, true, rows, fields, controls, List.of(back(p, "reports")), false);
    }

    Data showcase(Player p, UUID id) {
        Showcase.Stored stored = id == null ? null : plugin.showcase().stored(id);
        if (stored == null) return empty(p, "showcase", "showcase-expired");
        List<Row> rows = new ArrayList<>();
        for (int slot = 0; slot < stored.contents().length; slot++) {
            ItemStack item = stored.contents()[slot];
            // Showcase.take already replaces empty/air stacks with null in the immutable snapshot.
            if (item == null) continue;
            String label = text(p, slot >= 45 ? "panel.equipment-slot" : "panel.inventory-slot", "slot", slot >= 45 ? slot - 44 : slot + 1);
            var display = plugin.core().compat().platform().displayName(item);
            Ui.ItemIcon icon = Ui.item(item).tooltip(display);
            if (item.hasItemMeta()) {
                List<net.kyori.adventure.text.Component> lore = plugin.core().compat().platform().lore(item.getItemMeta());
                if (lore != null) for (var line : lore.stream().limit(7).toList()) icon.tooltip(line);
            }
            rows.add(new Row("slot-" + slot, label, "", icon,
                    List.of(new Field(text(p, "panel.item"), display), new Field(text(p, "panel.amount"), Integer.toString(item.getAmount()))), List.of()));
        }
        return new Data(text(p, "showcase-inventory-title", "player", stored.owner()), text(p, "panel.read-only"), Material.CHEST, true, rows, List.of(), List.of(),
                List.of(button(p, "inventory-view", "panel.inventory-view", Material.CHEST, id.toString(), true)), false);
    }

    Data empty(Player p, String name, String key) {
        return new Data(text(p, titleKey(name)), text(p, key), Material.PAPER, false, List.of(), List.of(), List.of(), List.of(), false);
    }
    Control button(Player p, String id, String key, Material icon, String target, boolean handover) {
        return new Control(id, text(p, key), icon, target, Kind.BUTTON, null, handover, null);
    }
    Control back(Player p, String target) { return button(p, target, "menu.back", Material.ARROW, "", true); }
    String text(Player p, String key, Object... placeholders) { return plugin.lang().plain(p, key, placeholders); }
    boolean off(Settings.Feature feature) { return feature != null && plugin.off(feature); }
    boolean permission(Player p, String permission) { return p.hasPermission("vystormchat." + permission); }
}
