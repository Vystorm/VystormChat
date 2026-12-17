package at.esoren.vystormchat.ui;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.alerts.Keywords;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.integrations.Money;
import at.esoren.vystormchat.messaging.PrivateMessages;
import at.esoren.vystormchat.moderation.internal.Durations;
import at.esoren.vystormchat.moderation.storage.MuteStore;
import at.esoren.vystormchat.profile.PlayerState;
import at.esoren.vystormchat.profile.Profile;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.compat.dialog.DialogInterface;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.compat.dialog.DialogBody;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import net.kyori.adventure.text.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * The chat menu ({@code /channel}, {@code /vchat}, Vystorm Core main menu → Community → Chat): every channel with
 * focus and show/hide on click, private message, reply, ignore list, keyword alerts, personal settings, social spy and, for staff,
 * clear chat, slow mode and mutes. Every button runs the same code as the matching command.
 * Server thread only.
 * Internal, not API.
 */
public final class ChatMenu {
    private static final int[] SLOW_STEPS = {0, 3, 5, 10, 30, 60};

    private final ChatPlugin plugin;

    /** Internal, not API. */
    public ChatMenu(ChatPlugin plugin) { this.plugin = plugin; }

    private PlatformCompatInterface platform() { return plugin.core().compat().platform(); }
    private Lang lang() { return plugin.lang(); }

    // ------------------------------------------------------------------ main page

    /** Internal, not API. */
    public void open(Player player) {
        if (plugin.refuse(player, Settings.Feature.CHAT_MENU)) return;
        if (!plugin.openPanel(player, "chat", "")) openChest(player);
    }

    void openChest(Player player) { openChest(player, 0); }

    private void openChest(Player player, int requestedPage) {
        if (plugin.refuse(player, Settings.Feature.CHAT_MENU)) return;
        Lang lang = lang();
        Settings settings = plugin.service().settings();
        List<Channel> channels = new ArrayList<>();
        PlayerState state = plugin.states().get(player.getUniqueId());
        for (Channel channel : settings.channels.values()) {
            if (!channel.readable(player::hasPermission) && !channel.writable(player::hasPermission)) continue;
            // party, city and faction chats only show up for members
            if (channel.scope().group() && (state == null || state.groupOf(channel.scope()) == null)) continue;
            channels.add(channel);
        }
        int channelRows = Math.clamp((Math.min(27, channels.size()) + 8) / 9, 1, 3);
        Menu menu = Menu.create(platform(), lang.component(player, "menu.title"), channelRows + 2);
        Channel focus = plugin.focus(player);
        Profile profile = plugin.profiles().get(player.getUniqueId());
        int page = clampPage(requestedPage, channels.size(), 27);
        List<Channel> visible = pageEntries(channels, page, 27);
        for (int i = 0; i < visible.size(); i++) {
            Channel channel = visible.get(i);
            menu.set(i, channelIcon(player, channel, channel.equals(focus), profile), (who, click) -> channelClick(who, channel, click, page));
        }
        int base = (channelRows + 1) * 9;
        if (!plugin.off(Settings.Feature.REPORTS))
            menu.set(base + 3, Menu.item(platform(), lang, player, Material.WRITABLE_BOOK, "reports.submit", null), (who, click) -> plugin.reports().reportDialog(who));
        boolean msg = player.hasPermission("vystormchat.msg") && !plugin.off(Settings.Feature.PRIVATE_MESSAGES);
        if (msg) menu.set(base, Menu.item(platform(), lang, player, Material.WRITABLE_BOOK, "menu.message", "menu.message-lore"), (who, click) -> messageDialog(who, ""));
        UUID partner = plugin.messages().partner(player.getUniqueId());
        String partnerName = partner == null ? null : partner.equals(PrivateMessages.CONSOLE) ? lang.plain(player, "panel.console") : name(partner);
        if (msg && partnerName != null)
            menu.set(base + 1, Menu.item(platform(), lang, player, Material.FEATHER, "menu.reply", "menu.reply-lore", "player", partnerName), (who, click) -> replyDialog(who, partner));
        if (msg && partner != null) {
            boolean locked = plugin.messages().locked(player.getUniqueId());
            menu.set(base - 8, Menu.item(platform(), lang, player, Material.TRIPWIRE_HOOK, locked
                    ? "reply-locked" : "reply-unlocked", null, "player", partnerName), (who, click) -> {
                lockReply(who, partner, !locked);
                openChest(who, page);
            });
        }
        menu.set(base - 5, Menu.item(platform(), lang, player, Material.COMPASS, "chat-hub", null), (who, click) -> who.performCommand("vmenu"));
        if (player.hasPermission("vystormchat.announce") && !plugin.off(Settings.Feature.ANNOUNCEMENTS))
            menu.set(base - 4, Menu.item(platform(), lang, player, Material.BELL, "announce.title", null), (who, click) -> plugin.announcements().open(who));
        paging(menu, player, base - 9, page, channels.size(), 27, next -> openChest(player, next));
        if (player.hasPermission("vystormchat.ignore") && !plugin.off(Settings.Feature.IGNORE))
            menu.set(base + 2, Menu.item(platform(), lang, player, Material.STRUCTURE_VOID, "menu.ignored", "menu.ignored-lore", "count", profile.ignored.size()), (who, click) -> ignored(who));
        menu.set(base + 4, Menu.item(platform(), lang, player, Material.COMPARATOR, "menu.settings", "menu.settings-lore"), (who, click) -> plugin.openSettings(who));
        if (player.hasPermission("vystormchat.keywords") && !plugin.off(Settings.Feature.KEYWORDS))
            menu.set(base + 5, Menu.item(platform(), lang, player, Material.NAME_TAG, "menu.keywords", "menu.keywords-lore",
                    "count", profile.keywords().size(), "limit", settings.keywordLimit), (who, click) -> keywords(who));
        if (player.hasPermission("vystormchat.spy") && !plugin.off(Settings.Feature.SOCIAL_SPY))
            menu.set(base + 6, Menu.item(platform(), lang, player, profile.spy() ? Material.ENDER_EYE : Material.ENDER_PEARL, profile.spy() ? "menu.spy-on" : "menu.spy-off", "menu.spy-lore"),
                    (who, click) -> { plugin.toggleSpy(who); openChest(who, page); });
        if (player.hasPermission("vystormchat.moderate"))
            menu.set(base + 8, Menu.item(platform(), lang, player, Material.IRON_BARS, "menu.moderation", "menu.moderation-lore"), (who, click) -> moderation(who));
        menu.open(player);
    }

    private ItemStack channelIcon(Player player, Channel channel, boolean focused, Profile profile) {
        Lang lang = lang();
        boolean read = channel.readable(player::hasPermission), write = channel.writable(player::hasPermission);
        boolean listening = profile.listening(channel);
        String state = focused ? "menu.state-focus" : !read ? "menu.state-write-only" : listening ? "menu.state-listening" : channel.autoJoin() ? "menu.state-hidden" : "menu.state-not-joined";
        Material material = Material.matchMaterial(channel.icon());
        ItemStack item = Menu.item(platform(), lang, player, material == null ? Material.OAK_SIGN : material, "menu.channel", null,
                "channel", channel.label(lang, lang.language(player)));
        List<net.kyori.adventure.text.Component> lore = new ArrayList<>();
        lore.add(lang.component(player, state));
        if (plugin.discord() != null && plugin.discord().outbound(channel)) lore.add(Component.text("→ Discord"));
        lore.add(lang.component(player, "menu.scope-" + channel.scope().name().toLowerCase(Locale.ROOT), "radius", channel.radius()));
        if (!channel.quickPrefix().isEmpty()) lore.add(lang.component(player, "menu.channel-prefix", "prefix", channel.quickPrefix()));
        lore.add(lang.component(player, "menu.channel-command", "command", plugin.shortcut(channel)));
        Money economy = plugin.hooks().money();
        double price = plugin.service().cost(channel, player, economy);
        if (price > 0) lore.add(lang.component(player, "menu.channel-cost", "price", economy.format(price)));
        int slow = plugin.service().slowMode(channel.id());
        if (slow > 0) lore.add(lang.component(player, "menu.channel-slow", "time", Durations.format(slow * 1000L)));
        lore.add(net.kyori.adventure.text.Component.empty());
        if (write && !focused) lore.add(lang.component(player, "menu.click-focus"));
        if (write) lore.add(lang.component(player, "send-once-click"));
        if (!write) lore.add(lang.component(player, "menu.cannot-write"));
        if (read && channel.leavable() && !plugin.off(Settings.Feature.CHANNEL_CHOICE)) lore.add(lang.component(player, listening ? "menu.click-hide" : "menu.click-show"));
        platform().editMeta(item, meta -> {
            platform().lore(meta, Menu.lines(lore));
            if (focused) meta.setEnchantmentGlintOverride(true);
        });
        return item;
    }

    private void channelClick(Player player, Channel channel, ClickType click, int page) {
        if (click == ClickType.SHIFT_LEFT && channel.writable(player::hasPermission)) {
            sendOnce(player, channel, () -> openChest(player, page));
            return;
        }
        if (click.isRightClick()) {
            if (channel.leavable() && channel.readable(player::hasPermission) && !plugin.off(Settings.Feature.CHANNEL_CHOICE)) {
                Profile profile = plugin.profiles().get(player.getUniqueId());
                plugin.listen(player, channel, !profile.listening(channel));
            }
        } else if (channel.writable(player::hasPermission)) {
            plugin.focus(player, channel);
        }
        openChest(player, page);
    }

    void sendOnce(Player player, Channel channel) { sendOnce(player, channel, () -> open(player)); }

    void sendOnce(Player player, Channel channel, Runnable back) {
        dialogs().prompt(plugin.owner(), player, lang().plain(player, "send-once-title", "channel", channel.label(lang(), lang().language(player))),
                lang().plain(player, "menu.scope-" + channel.scope().name().toLowerCase(Locale.ROOT), "radius", channel.radius()), "", text -> {
                    Channel current = plugin.service().settings().channel(channel.id());
                    if (current != channel) { lang().send(player, "panel.stale"); return; }
                    if (text != null && !text.isBlank() && player.hasPermission("vystormchat.use"))
                        plugin.sendTo(player, current, text, ChatService.Source.COMMAND);
                    back.run();
                }, back, Player::isOnline);
    }

    // ------------------------------------------------------------------ private message dialog

    /** Dialog with player name (pre-filled when known) and message. */
    void messageDialog(Player player, String target) {
        if (!player.hasPermission("vystormchat.msg")) { lang().send(player, "no-permission"); return; }
        if (plugin.refuse(player, Settings.Feature.PRIVATE_MESSAGES)) return;
        Lang lang = lang();
        List<DialogInput> inputs = new ArrayList<>();
        inputs.add(DialogInput.text("player", lang.component(player, "dialog.message-player")).initial(target == null ? "" : target).maxLength(16).build());
        inputs.add(DialogInput.text("message", lang.component(player, "dialog.message-text")).maxLength(256).width(300).build());
        dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, "dialog.message-title"), List.of(), inputs,
                List.of(new DialogButton(lang.component(player, "dialog.send"), (who, response) -> {
                    if (!who.hasPermission("vystormchat.msg")) { lang.send(who, "no-permission"); return; }
                    String name = response.getText("player"), text = response.getText("message");
                    if (name == null || name.isBlank() || text == null || text.isBlank()) { lang.send(who, "usage-msg"); return; }
                    plugin.messages().send(who, name.trim(), text);
                })), Player::isOnline, () -> {}, lang.plain(player, "dialog.cancel"), 2));
    }

    void replyDialog(Player player, UUID partner) {
        if (!player.hasPermission("vystormchat.msg") || plugin.refuse(player, Settings.Feature.PRIVATE_MESSAGES)) return;
        String name = partner.equals(PrivateMessages.CONSOLE) ? lang().plain(player, "panel.console") : name(partner);
        dialogs().prompt(plugin.owner(), player, lang().plain(player, "menu.reply", "player", name),
                lang().ref("dialog.message-text"), "", text -> {
                    if (player.hasPermission("vystormchat.msg") && text != null && !text.isBlank()) plugin.messages().reply(player, partner, text);
                }, () -> {}, Player::isOnline);
    }

    void lockReply(Player player, UUID shown, boolean lock) {
        if (!player.hasPermission("vystormchat.msg")) return;
        if (!shown.equals(plugin.messages().partner(player.getUniqueId()))) lang().send(player, "panel.stale");
        else if (lock != plugin.messages().locked(player.getUniqueId())) plugin.messages().toggleReplyLock(player);
    }

    // ------------------------------------------------------------------ ignore list

    /** Internal, not API. */
    public void ignored(Player player) {
        if (plugin.refuse(player, Settings.Feature.IGNORE)) return;
        if (!plugin.openPanel(player, "ignored", "")) ignoredChest(player);
    }

    void ignoredChest(Player player) { ignoredChest(player, 0); }

    private void ignoredChest(Player player, int requestedPage) {
        if (!player.hasPermission("vystormchat.ignore") || plugin.refuse(player, Settings.Feature.IGNORE)) return;
        Lang lang = lang();
        Profile profile = plugin.profiles().get(player.getUniqueId());
        List<UUID> ignored = profile.ignored.stream().sorted().toList();
        Menu menu = Menu.create(platform(), lang.component(player, "menu.ignored-title"), Math.clamp((Math.min(45, ignored.size()) + 8) / 9 + 1, 2, 6));
        int page = clampPage(requestedPage, ignored.size(), 45);
        List<UUID> visible = pageEntries(ignored, page, 45);
        for (int i = 0; i < visible.size(); i++) {
            UUID other = visible.get(i);
            String name = name(other);
            menu.set(i, head(player, other, "menu.ignored-entry", "menu.ignored-entry-lore", name), (who, click) -> {
                plugin.setIgnore(who, Bukkit.getOfflinePlayer(other), false);
                ignoredChest(who, page);
            });
        }
        int last = menu.getInventory().getSize() - 9;
        menu.set(last, Menu.item(platform(), lang, player, Material.ARROW, "menu.back", null), (who, click) -> open(who));
        menu.set(last + 4, Menu.item(platform(), lang, player, Material.NAME_TAG, "menu.ignore-add", "menu.ignore-add-lore"), (who, click) -> ignoreDialog(who, () -> ignoredChest(who, page)));
        paging(menu, player, last, page, ignored.size(), 45, next -> ignoredChest(player, next));
        menu.open(player);
    }

    void ignoreDialog(Player who) { ignoreDialog(who, () -> ignored(who)); }

    private void ignoreDialog(Player who, Runnable back) {
        if (!who.hasPermission("vystormchat.ignore") || plugin.refuse(who, Settings.Feature.IGNORE)) return;
        dialogs().prompt(plugin.owner(), who, lang().ref("dialog.ignore-title"), lang().ref("dialog.ignore-question"), "", name -> {
                    if (!who.hasPermission("vystormchat.ignore")) return;
                    if (name == null || name.isBlank()) return;
                    plugin.ignoreCommand(who, name.trim(), true);
                    back.run();
                }, () -> {}, p -> p.isOnline() && p.hasPermission("vystormchat.ignore"));
    }

    // ------------------------------------------------------------------ keyword alerts

    /** The player's keywords: remove, add, pause/resume and test, the same actions as {@code /vchat keywords}. */
    void keywords(Player player) {
        if (plugin.refuse(player, Settings.Feature.KEYWORDS)) return;
        if (!player.hasPermission("vystormchat.keywords")) { lang().send(player, "no-permission"); return; }
        if (!plugin.openPanel(player, "keywords", "")) keywordsChest(player);
    }

    void keywordsChest(Player player) {
        if (!player.hasPermission("vystormchat.keywords")) { lang().send(player, "no-permission"); return; }
        if (plugin.off(Settings.Feature.KEYWORDS)) return;
        Lang lang = lang();
        Profile profile = plugin.profiles().get(player.getUniqueId());
        List<String> keywords = profile.keywords();
        Menu menu = Menu.create(platform(), lang.component(player, "menu.keywords-title"), Math.clamp((Math.min(45, keywords.size()) + 8) / 9 + 1, 2, 6));
        for (int i = 0; i < keywords.size() && i < 45; i++) {
            String keyword = keywords.get(i);
            menu.set(i, Menu.item(platform(), lang, player, Material.NAME_TAG, "menu.keyword-entry", "menu.keyword-entry-lore", "keyword", keyword),
                    (who, click) -> keywordRun(who, () -> Keywords.remove(plugin, who.getUniqueId(), keyword)));
        }
        int last = menu.getInventory().getSize() - 9;
        menu.set(last, Menu.item(platform(), lang, player, Material.ARROW, "menu.back", null), (who, click) -> open(who));
        menu.set(last + 3, Menu.item(platform(), lang, player, Material.WRITABLE_BOOK, "menu.keyword-add", "menu.keyword-add-lore"),
                (who, click) -> keywordPrompt(who, "dialog.keyword-add-title", "dialog.keyword-add-question",
                        text -> Keywords.add(plugin, who.getUniqueId(), text)));
        boolean on = profile.keywordAlerts();
        menu.set(last + 4, Menu.item(platform(), lang, player, on ? Material.BELL : Material.GRAY_DYE, on ? "menu.keyword-alerts-on" : "menu.keyword-alerts-off", "menu.keyword-alerts-lore"),
                (who, click) -> keywordRun(who, () -> Keywords.state(plugin, who.getUniqueId(), !plugin.profiles().get(who.getUniqueId()).keywordAlerts())));
        menu.set(last + 5, Menu.item(platform(), lang, player, Material.SPYGLASS, "menu.keyword-test", "menu.keyword-test-lore"),
                (who, click) -> keywordPrompt(who, "dialog.keyword-test-title", "dialog.keyword-test-question",
                        text -> Keywords.test(plugin, who.getUniqueId(), text)));
        menu.open(player);
    }

    private void keywordPrompt(Player who, String title, String question, java.util.function.Function<String, Keywords.Reply> action) {
        if (!who.hasPermission("vystormchat.keywords") || plugin.refuse(who, Settings.Feature.KEYWORDS)) return;
        dialogs().prompt(plugin.owner(), who, lang().ref(title), lang().ref(question), "", text -> {
                    if (!who.hasPermission("vystormchat.keywords") || plugin.off(Settings.Feature.KEYWORDS)) return;
                    if (text == null || text.isBlank()) { keywords(who); return; }
                    keywordRun(who, () -> action.apply(text));
                }, () -> { if (who.isOnline()) keywords(who); }, p -> p.isOnline() && p.hasPermission("vystormchat.keywords"));
    }

    private void keywordRun(Player who, java.util.function.Supplier<Keywords.Reply> action) {
        if (!who.hasPermission("vystormchat.keywords") || plugin.off(Settings.Feature.KEYWORDS)) return;
        Keywords.Reply reply = action.get();
        lang().send(who, reply.key(), reply.placeholders());
        keywords(who);
    }

    // ------------------------------------------------------------------ moderation

    /** Internal, not API. */
    public void moderation(Player player) {
        if (plugin.refuse(player, Settings.Feature.CHAT_MENU)) return;
        if (!plugin.openPanel(player, "moderation", "")) moderationChest(player);
    }

    void moderationChest(Player player) {
        if (!player.hasPermission("vystormchat.moderate")) { lang().send(player, "no-permission"); return; }
        Lang lang = lang();
        Menu menu = Menu.create(platform(), lang.component(player, "menu.moderation-title"), 3);
        if (player.hasPermission("vystormchat.clearchat") && !plugin.off(Settings.Feature.CLEAR_CHAT))
            menu.set(10, Menu.item(platform(), lang, player, Material.SPONGE, "menu.clear", "menu.clear-lore"), (who, click) ->
                    confirmClear(who, () -> moderation(who)));
        if (player.hasPermission("vystormchat.slowmode") && !plugin.off(Settings.Feature.SLOW_MODE)) {
            int current = plugin.service().slowMode(null);
            menu.set(12, Menu.item(platform(), lang, player, Material.CLOCK, current > 0 ? "menu.slow-on" : "menu.slow-off", "menu.slow-lore",
                    "time", Durations.format(current * 1000L)), (who, click) -> {
                int now = plugin.service().slowMode(null);
                int index = 0;
                for (int i = 0; i < SLOW_STEPS.length; i++) if (SLOW_STEPS[i] == now) index = i;
                int next = SLOW_STEPS[Math.floorMod(index + (click.isRightClick() ? -1 : 1), SLOW_STEPS.length)];
                plugin.slowMode(who, null, next);
                moderation(who);
            });
        }
        if (player.hasPermission("vystormchat.mute") && !plugin.off(Settings.Feature.MUTES)) {
            menu.set(14, Menu.item(platform(), lang, player, Material.PAPER, "menu.mutes", "menu.mutes-lore", "count", plugin.mutes().list(System.currentTimeMillis()).size()),
                    (who, click) -> mutes(who, true));
            menu.set(16, Menu.item(platform(), lang, player, Material.LEAD, "menu.mute-player", "menu.mute-player-lore"), (who, click) -> muteDialog(who, ""));
        }
        menu.set(18, Menu.item(platform(), lang, player, Material.ARROW, "menu.back", null), (who, click) -> open(who));
        if (!plugin.off(Settings.Feature.REPORTS))
            menu.set(20, Menu.item(platform(), lang, player, Material.WRITABLE_BOOK, "reports.title", null), (who, click) -> plugin.reports().list(who, 0));
        menu.open(player);
    }

    /** Internal, not API. */
    public void confirmClear(Player player, Runnable cancel) {
        dialogs().confirm(plugin.owner(), player, lang().ref("dialog.clear-title"), lang().ref("dialog.clear-question"),
                () -> plugin.clearChat(player), cancel, Player::isOnline);
    }

    /** Internal, not API. */
    public void mutes(Player player) { mutes(player, false); }

    void mutes(Player player, boolean fromModeration) {
        if (plugin.refuse(player, Settings.Feature.MUTES)) return;
        if (!plugin.openPanel(player, "mutes", fromModeration ? "moderation" : "")) mutesChest(player, fromModeration, 0);
    }

    void mutesChest(Player player, boolean fromModeration, int requestedPage) {
        if (!player.hasPermission("vystormchat.mute")) { lang().send(player, "no-permission"); return; }
        if (plugin.off(Settings.Feature.MUTES)) return;
        Lang lang = lang();
        long now = System.currentTimeMillis();
        List<MuteStore.Mute> mutes = plugin.mutes().list(now);
        Menu menu = Menu.create(platform(), lang.component(player, "menu.mutes-title"), Math.clamp((Math.min(45, mutes.size()) + 8) / 9 + 1, 2, 6));
        int page = clampPage(requestedPage, mutes.size(), 45);
        List<MuteStore.Mute> visible = pageEntries(mutes, page, 45);
        for (int i = 0; i < visible.size(); i++) {
            MuteStore.Mute mute = visible.get(i);
            ItemStack head = head(player, mute.player(), "menu.mute-entry", null, mute.name());
            platform().editMeta(head, meta -> platform().lore(meta, Menu.lines(lang.lines(player, "menu.mute-entry-lore",
                    "time", mute.permanent() ? lang.plain(player, "permanent") : Durations.format(mute.remaining(now)),
                    "reason", mute.reason().isBlank() ? "-" : mute.reason(), "by", mute.by()))));
            menu.set(i, head, (who, click) -> dialogs().confirm(plugin.owner(), who, lang.ref("dialog.unmute-title"), lang.ref("dialog.unmute-question"),
                    () -> { plugin.unmute(who, Bukkit.getOfflinePlayer(mute.player())); mutesChest(who, fromModeration, page); }, () -> mutesChest(who, fromModeration, page), Player::isOnline));
        }
        int last = menu.getInventory().getSize() - 9;
        menu.set(last, Menu.item(platform(), lang, player, fromModeration ? Material.ARROW : Material.BARRIER, fromModeration ? "menu.back" : "chat-close", null), (who, click) -> {
            if (fromModeration) moderation(who); else who.closeInventory();
        });
        paging(menu, player, last, page, mutes.size(), 45, next -> mutesChest(player, fromModeration, next));
        menu.set(last + 4, Menu.item(platform(), lang, player, Material.LEAD, "menu.mute-player", "menu.mute-player-lore"), (who, click) -> muteDialog(who, "", () -> mutesChest(who, fromModeration, page)));
        menu.open(player);
    }

    /** Dialog: player, duration (empty = until unmuted), reason. */
    void muteDialog(Player player, String target) { muteDialog(player, target, () -> {}); }

    private void muteDialog(Player player, String target, Runnable back) {
        if (!player.hasPermission("vystormchat.mute")) { lang().send(player, "no-permission"); return; }
        if (plugin.refuse(player, Settings.Feature.MUTES)) return;
        Lang lang = lang();
        List<DialogInput> inputs = List.of(
                DialogInput.text("player", lang.component(player, "dialog.mute-player")).initial(target == null ? "" : target).maxLength(16).build(),
                DialogInput.text("time", lang.component(player, "dialog.mute-time")).initial("30m").maxLength(16).build(),
                DialogInput.text("reason", lang.component(player, "dialog.mute-reason")).maxLength(100).width(300).build());
        dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, "dialog.mute-title"),
                List.of(DialogBody.plainMessage(lang.component(player, "dialog.mute-help"), 300)), inputs,
                List.of(new DialogButton(lang.component(player, "dialog.mute"), (who, response) -> {
                    if (!who.hasPermission("vystormchat.mute")) { lang.send(who, "no-permission"); return; }
                    String name = response.getText("player");
                    if (name == null || name.isBlank()) return;
                    String time = response.getText("time");
                    long millis = Durations.muteTime(time);
                    if (millis < 0) { lang.send(who, "mute-time-required"); return; }
                    OfflinePlayer offline = plugin.offline(name.trim());
                    if (offline == null) { lang.send(who, "player-unknown", "player", name.trim()); return; }
                    String reason = response.getText("reason");
                    plugin.mute(who, offline, millis, reason == null ? "" : reason.trim());
                    back.run();
                })), Player::isOnline, back, lang.plain(player, "dialog.cancel"), 2));
    }

    // ------------------------------------------------------------------ helpers

    static int clampPage(int requested, int size, int capacity) {
        return Math.clamp(requested, 0, Math.max(0, (size - 1) / capacity));
    }

    static <T> List<T> pageEntries(List<T> entries, int page, int capacity) {
        int start = page * capacity;
        return entries.subList(start, Math.min(start + capacity, entries.size()));
    }

    private void paging(Menu menu, Player player, int base, int page, int size, int capacity, java.util.function.IntConsumer open) {
        if (page > 0) menu.set(base + 6, Menu.item(platform(), lang(), player, Material.ARROW, "reports.previous", null),
                (who, click) -> open.accept(page - 1));
        if (page < clampPage(Integer.MAX_VALUE, size, capacity))
            menu.set(base + 8, Menu.item(platform(), lang(), player, Material.ARROW, "reports.next", null),
                    (who, click) -> open.accept(page + 1));
    }

    private ItemStack head(Player viewer, UUID id, String nameKey, String loreKey, String name) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        platform().editMeta(head, SkullMeta.class, meta -> {
            meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));
            platform().displayName(meta, Menu.plain(lang().component(viewer, nameKey, "player", name)));
            if (loreKey != null) platform().lore(meta, Menu.lines(lang().lines(viewer, loreKey, "player", name)));
        });
        return head;
    }

    /** Internal, not API. */
    public static String name(UUID id) {
        Player online = Bukkit.getPlayer(id);
        if (online != null) return online.getName();
        String name = Bukkit.getOfflinePlayer(id).getName();
        return name == null ? id.toString().substring(0, 8) : name;
    }

    private DialogInterface dialogs() { return plugin.core().dialogs(); }
}
