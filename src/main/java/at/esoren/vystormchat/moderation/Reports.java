package at.esoren.vystormchat.moderation;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.moderation.internal.Durations;
import at.esoren.vystormchat.moderation.storage.ReportStore;
import at.esoren.vystormchat.ui.ChatMenu;
import at.esoren.vystormchat.ui.Menu;

import java.util.*;
import java.util.function.Consumer;
import java.time.Instant;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Staff-only case history, explicit timed moderation, and player reports with durable abuse limits. Server thread only. Internal, not API. */
public final class Reports {
    private final ChatPlugin plugin;
    private final ReportStore store;
    private int notices;
    private boolean capacityNoticePending;
    /** Internal, not API. */
    public Reports(ChatPlugin plugin, ReportStore store) {
        this.plugin = plugin;
        this.store = store;
    }
    private boolean user(Player p) {
        return p.isOnline() && p.hasPermission("vystormchat.use");
    }
    private boolean staff(Player p) {
        return user(p) && p.hasPermission("vystormchat.moderate");
    }
    /** reports.enabled in config.yml: when off every entry point answers "feature-off"; saved cases stay in reports.yml. */
    private boolean off(Player p) {
        return plugin.refuse(p, Settings.Feature.REPORTS);
    }
    private boolean mutesOff(Player p) {
        return plugin.refuse(p, Settings.Feature.MUTES);
    }
    private void result(Player p, ReportStore.Result r) {
        plugin.lang().send(p, "reports.result-" + r.name().toLowerCase(Locale.ROOT));
    }
    /** Internal, not API. */
    public void submit(Player p, String name, String reason) {
        if (!user(p) || off(p)) return;
        OfflinePlayer target = plugin.offline(name);
        if (target == null) {
            plugin.lang().send(p, "player-unknown", "player", name);
            return;
        }
        String targetName = Objects.toString(target.getName(), name);
        ReportStore.Result outcome = store.submit(p.getUniqueId(), p.getName(), target.getUniqueId(), targetName, reason, System.currentTimeMillis());
        if (outcome == ReportStore.Result.COOLDOWN) plugin.lang().send(p, "reports.result-cooldown", "time",
                Durations.format(store.reporterWait(p.getUniqueId(), System.currentTimeMillis())));
        else result(p, outcome);
        if (outcome == ReportStore.Result.FULL && !capacityNoticePending) {
            capacityNoticePending = true;
            plugin.tasks().later(100L, () -> {
                capacityNoticePending = false;
                if (!plugin.off(Settings.Feature.REPORTS)) staffNotice("report-capacity");
            });
        }
        if (outcome == ReportStore.Result.SAVED && notices++ == 0) plugin.tasks().later(100L, () -> {
            int count = notices;
            notices = 0;
            if (plugin.off(Settings.Feature.REPORTS)) return;
            staffNotice("reports-new", "count", count);
        });
        // discord.reports.enabled: a copy for the staff webhook, only for a report that was really saved
        if (outcome == ReportStore.Result.SAVED && plugin.discord() != null) plugin.discord().report(p.getName(), targetName, reason);
    }
    private void staffNotice(String key, Object... fields) {
        for (Player moderator : Bukkit.getOnlinePlayers()) if (staff(moderator))
            plugin.core().compat().platform().sendMessage(moderator, plugin.lang().component(moderator, key, fields)
                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/vchat reports")));
    }

    private void prompt(Player p, String key, String initial, boolean moderator, Consumer<String> action) {
        p.closeInventory();
        plugin.core().dialogs().prompt(plugin.owner(), p, plugin.lang().ref("reports.title"), plugin.lang().ref("reports." + key), initial,
                text -> {
                    if ((moderator ? staff(p) : user(p)) && text != null && !off(p)) action.accept(text);
                }, () -> {}, moderator ? this::staff : this::user);
    }
    /** Internal, not API. */
    public void reportDialog(Player p) {
        if (user(p) && !off(p)) prompt(p, "player-prompt", "", false, name -> prompt(p, "reason-prompt", "", false, reason -> submit(p, name.strip(), reason)));
    }
    /** Internal, not API. */
    public void list(Player p, int page) {
        if (off(p)) return;
        if (!plugin.openPanel(p, "reports", Integer.toString(page))) listChest(p, page);
    }
    /** Internal, not API. */
    public void listChest(Player p, int page) {
        if (!staff(p) || off(p)) return;
        if (store.unavailable()) { result(p, ReportStore.Result.UNAVAILABLE); return; }
        var rows = store.list(System.currentTimeMillis());
        int current = Math.clamp(page, 0, Math.max(0, (rows.size() - 1) / 45));
        Menu menu = Menu.create(plugin.core().compat().platform(), plugin.lang().component(p, "reports.title"), 6);
        for (int i = current * 45; i < Math.min(rows.size(), current * 45 + 45); i++) {
            var r = rows.get(i);
            menu.set(i - current * 45, icon(p, Material.WRITABLE_BOOK, Component.text(r.targetName()),
                    plugin.lang().component(p, "reports.by", "player", r.reporterName()), state(p, r), Component.text(shortText(r.reason(), 80))),
                    (who, click) -> detail(who, r.id(), 0));
        }
        menu.set(45, button(p, Material.ARROW, "previous"), (who, click) -> list(who, current - 1));
        menu.set(49, button(p, Material.ARROW, "back"), (who, click) -> plugin.menu().moderation(who));
        menu.set(53, button(p, Material.ARROW, "next"), (who, click) -> list(who, current + 1));
        menu.open(p);
    }
    private Component state(Player p, ReportStore.Report r) {
        if (r.open(System.currentTimeMillis()) && r.lastActivity() + ReportStore.RETENTION - System.currentTimeMillis() < 7L * 24 * 3600_000)
            return plugin.lang().component(p, "report-expiry", "time", Durations.format(r.lastActivity() + ReportStore.RETENTION - System.currentTimeMillis()));
        return plugin.lang().component(p, "reports." + (r.open(System.currentTimeMillis()) ? "open" : r.closed() ? "closed" : "expired"));
    }
    /** Internal, not API. */
    public void detail(Player p, UUID id, int page) {
        if (off(p)) return;
        if (!plugin.openPanel(p, "report", id + ":" + page)) detailChest(p, id, page);
    }
    /** Internal, not API. */
    public void detailChest(Player p, UUID id, int page) {
        if (!staff(p) || off(p)) return;
        var r = store.get(id);
        if (r == null) return;
        Menu menu = Menu.create(plugin.core().compat().platform(), plugin.lang().component(p, "reports.case", "player", r.targetName()), 6);
        menu.set(0, icon(p, Material.PAPER, Component.text(r.targetName()), Component.text(r.id().toString()), plugin.lang().component(p, "reports.by", "player", r.reporterName()),
                Component.text(Instant.ofEpochMilli(r.created()).toString()), state(p, r), Component.text(r.reason())), null);
        var mute = plugin.mutes().active(r.target(), System.currentTimeMillis());
        menu.set(8, icon(p, Material.CLOCK, plugin.lang().component(p, "reports.current-mute"),
                Component.text(mute == null ? plugin.lang().plain(p, "reports.none") : mute.permanent() ? plugin.lang().plain(p, "permanent") : Durations.format(mute.remaining(System.currentTimeMillis())))), null);
        var timeline = plugin.mutes().timeline(r);
        int current = Math.clamp(page, 0, Math.max(0, (timeline.size() - 1) / 27));
        for (int i = current * 27; i < Math.min(timeline.size(), current * 27 + 27); i++) {
            var e = timeline.get(timeline.size() - 1 - i);
            menu.set(9 + i - current * 27, icon(p, Material.BOOK, plugin.lang().component(p, "reports.event-" + e.kind()), Component.text(Instant.ofEpochMilli(e.at()).toString()),
                    Component.text(ChatMenu.name(e.actor())), Component.text(e.text())), null);
        }
        menu.set(36, button(p, Material.ARROW, "previous"), (who, click) -> detail(who, id, current - 1));
        menu.set(44, button(p, Material.ARROW, "next"), (who, click) -> detail(who, id, current + 1));
        menu.set(45, button(p, Material.ARROW, "back"), (who, click) -> list(who, 0));
        menu.set(46, button(p, Material.FEATHER, "note"), (who, click) -> edit(who, id, "note", current));
        menu.set(47, button(p, Material.EMERALD, !r.open(System.currentTimeMillis()) ? "reopen" : "resolve"), (who, click) -> edit(who, id, "status", current));
        if (p.hasPermission("vystormchat.mute") && !plugin.off(Settings.Feature.MUTES)) {
            menu.set(50, button(p, Material.LEAD, "mute"), (who, click) -> muteDialog(who, id));
            if (mute != null) menu.set(51, button(p, Material.SHEARS, "unmute"), (who, click) -> confirmAction(who, id, 0, true));
        }
        menu.open(p);
    }
    /** Internal, not API. */
    public ReportStore store() {
        return store;
    }
    /** Internal, not API. */
    public void edit(Player p, UUID id, String requested, int page) {
        if (!staff(p) || off(p)) return;
        var latest = store.get(id);
        if (latest == null) return;
        String action = requested.equals("note") ? "note" : !latest.open(System.currentTimeMillis()) ? "reopen" : "resolve";
        prompt(p, "note-prompt", "", true, text -> {
            // A different moderator may have changed the case while this prompt was open.
            var current = store.get(id);
            if (current == null) {
                result(p, ReportStore.Result.MISSING);
                return;
            }
            if (!action.equals("note") && current != latest) {
                detail(p, id, page);
                return;
            }
            result(p, store.update(id, p.getUniqueId(), action, text, System.currentTimeMillis()));
            detail(p, id, page);
        });
    }
    /** Internal, not API. */
    public void muteDialog(Player p, UUID id) {
        if (!staff(p) || !p.hasPermission("vystormchat.mute") || off(p) || mutesOff(p) || store.get(id) == null) return;
        prompt(p, "duration-prompt", "30m", true, text -> {
            long duration = Durations.muteTime(text.strip());
            if (duration <= 0 || duration > 7L * 24 * 60 * 60_000) {
                result(p, ReportStore.Result.INVALID);
                return;
            }
            prompt(p, "reason-prompt", "", true, reason -> {
                if (ReportStore.valid(reason, 120)) confirmAction(p, id, duration, false, reason);
                else result(p, ReportStore.Result.INVALID);
            });
        });
    }
    /** Internal, not API. */
    public void confirmAction(Player p, UUID id, long duration, boolean unmute) {
        confirmAction(p, id, duration, unmute, "");
    }

    private void confirmAction(Player p, UUID id, long duration, boolean unmute, String reason) {
        if (!staff(p) || !p.hasPermission("vystormchat.mute") || off(p) || mutesOff(p)) return;
        var proposal = store.get(id);
        if (proposal == null) return;
        var existing = plugin.mutes().active(proposal.target(), System.currentTimeMillis());
        if (unmute && existing == null) { plugin.lang().send(p, "not-muted", "player", proposal.targetName()); return; }
        String change = proposal.targetName() + " — " + (unmute ? plugin.lang().plain(p, "reports.unmute") : Durations.format(duration));
        if (existing != null) change += " (" + (existing.permanent() ? plugin.lang().plain(p, "permanent")
                : Durations.format(existing.remaining(System.currentTimeMillis()))) + " " + existing.reason() + ")";
        if (!unmute) change += " → " + reason;
        p.closeInventory();
        plugin.core().dialogs().confirm(plugin.owner(), p, plugin.lang().ref("reports." + (unmute ? "unmute" : "mute")), net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().escapeTags(change), () -> {
            if (!staff(p) || !p.hasPermission("vystormchat.mute") || off(p) || mutesOff(p)) return;
            var r = store.get(id);
            if (r == null || !Objects.equals(existing, plugin.mutes().active(r.target(), System.currentTimeMillis()))) { detail(p, id, 0); return; }
            // A durable request precedes the change; the result follows it.
            var saved = store.update(id, p.getUniqueId(), unmute ? "unmute-request" : "mute-request", unmute ? id.toString() : Durations.format(duration) + " — " + reason, System.currentTimeMillis());
            if (saved != ReportStore.Result.SAVED) {
                result(p, saved);
                return;
            }
            OfflinePlayer target = Bukkit.getOfflinePlayer(r.target());
            boolean success = unmute ? plugin.unmute(p, target) : plugin.applyMute(p, target, duration, reason);
            var active = plugin.mutes().active(r.target(), System.currentTimeMillis());
            String outcome = (success ? "OK" : "Failed") + (active == null ? "" : " — " + (active.permanent() ? "permanent" : Instant.ofEpochMilli(active.until())));
            var recorded = store.update(id, p.getUniqueId(), "outcome", outcome, System.currentTimeMillis());
            if (recorded != ReportStore.Result.SAVED) result(p, recorded);
            detail(p, id, 0);
        }, () -> detail(p, id, 0), this::staff);
    }
    /** Internal, not API. */
    public static String shortText(String s, int max) {
        return s.codePointCount(0, s.length()) <= max ? s : s.substring(0, s.offsetByCodePoints(0, max)) + "…";
    }
    private ItemStack button(Player p, Material material, String key) {
        return Menu.item(plugin.core().compat().platform(), plugin.lang(), p, material, "reports." + key, null);
    }
    private ItemStack icon(Player p, Material material, Component title, Component... lore) {
        var platform = plugin.core().compat().platform();
        ItemStack i = new ItemStack(material);
        platform.editMeta(i, m -> {
            platform.displayName(m, Menu.plain(title));
            platform.lore(m, Menu.lines(Arrays.asList(lore)));
        });
        return i;
    }
}
