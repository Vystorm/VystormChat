package at.esoren.vystormchat.messaging;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.format.Emojis;
import at.esoren.vystormchat.format.Formats;
import at.esoren.vystormchat.format.internal.Links;
import at.esoren.vystormchat.format.internal.PlayerText;
import at.esoren.vystormchat.moderation.storage.MuteStore;
import at.esoren.vystormchat.profile.Profile;
import at.esoren.vystormchat.tabs.ChatTabs;

import Vystorm.vystorm_core.lang.Lang;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /vchat msg}, {@code /r} and social spy. Private messages pass the same mute, spam, word and link checks as chat,
 * respect ignore lists and the "allow private messages" setting, and hidden (vanished) players count as offline.
 * Server thread.
 * Server thread only for Bukkit operations. Snapshot reads may run on any thread.
 * Internal, not API.
 */
public final class PrivateMessages {
    /** Reply partner id used for the console. Internal, not API. */
    public static final UUID CONSOLE = new UUID(0, 0);

    private final ChatPlugin plugin;
    private final ReplyTargets replies = new ReplyTargets();

    /** Internal, not API. */
    public PrivateMessages(ChatPlugin plugin) { this.plugin = plugin; }

    private final java.util.Map<UUID, java.util.Map<UUID, Long>> conversations = new java.util.HashMap<>();
    private final java.util.Map<UUID, Integer> privacy = new java.util.HashMap<>();

    /** Internal, not API. */
    public void forget(UUID player) {
        replies.forget(player);
        conversations.remove(player);
        conversations.values().forEach(peers -> peers.remove(player));
        privacy.remove(player);
    }

    private void privacyNotice(CommandSender sender, Settings settings) {
        if (!(sender instanceof Player p)) return;
        int flags = (settings.active(Settings.Feature.PM_LOG) ? 1 : 0) | (settings.enabled(Settings.Feature.SOCIAL_SPY) ? 2 : 0);
        Integer previous = privacy.put(p.getUniqueId(), flags);
        if (previous != null && previous == flags) return;
        if ((flags & 1) != 0) plugin.lang().send(p, "pm-recorded");
        if ((flags & 2) != 0) plugin.lang().send(p, "pm-staff");
    }

    /** Internal, not API. */
    public UUID partner(UUID player) { return replies.partner(player); }

    /** Internal, not API. */
    public boolean locked(UUID id) { return replies.locked(id); }

    /** Internal, not API. */
    public void toggleReplyLock(Player player) {
        if (plugin.refuse(player, Settings.Feature.PRIVATE_MESSAGES)) return;
        UUID id = player.getUniqueId();
        if (replies.unlock(id)) { plugin.lang().send(player, "reply-lock-off"); return; }
        UUID partner = replies.partner(id);
        if (partner == null) { plugin.lang().send(player, "reply-nobody"); return; }
        Player target = partner.equals(CONSOLE) ? null : Bukkit.getPlayer(partner);
        if (!partner.equals(CONSOLE) && (target == null || !player.canSee(target) && !player.hasPermission("vystormchat.seehidden"))) {
            plugin.lang().send(player, "reply-offline");
            return;
        }
        replies.lock(id);
        plugin.lang().send(player, "reply-lock-on", "player", target == null ? "Console" : target.getName());
    }

    /** Finds an online player the sender may see: exact name first, then the closest start of a name. Internal, not API. */
    public static Player find(CommandSender sender, String name) {
        return pick(Bukkit.getOnlinePlayers(), name, other -> !(sender instanceof Player player) || player.canSee(other)
                || player.hasPermission("vystormchat.seehidden"));
    }

    /**
     * The player named {@code name} (case ignored), else the one whose name starts with it and is shortest (as
     * Bukkit's own lookup), among the players {@code visible} lets through only: a hidden (vanished) player never
     * shadows a visible one with a similar name, and is never found; its exact name finds nobody. Pure.
     */
    static Player pick(java.util.Collection<? extends Player> online, String name, java.util.function.Predicate<Player> visible) {
        if (name == null || name.isEmpty()) return null;
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        Player best = null;
        for (Player other : online) {
            String candidate = other.getName();
            if (candidate == null) continue;
            String low = candidate.toLowerCase(java.util.Locale.ROOT);
            // the exact name of a hidden player: "not found", never a similar visible name (the message was meant for them)
            if (low.equals(lower)) return visible.test(other) ? other : null;
            if (!visible.test(other)) continue;
            if (low.startsWith(lower) && (best == null || candidate.length() < best.getName().length())) best = other;
        }
        return best;
    }

    /** Internal, not API. */
    public void send(CommandSender from, String targetName, String text) {
        if (plugin.refuse(from, Settings.Feature.PRIVATE_MESSAGES)) return;
        Lang lang = plugin.lang();
        Player target = find(from, targetName);
        if (target == null && from instanceof Player player && targetName.equalsIgnoreCase("Console") && CONSOLE.equals(replies.partner(player.getUniqueId()))) {
            // "Reply" in the chat menu after the console wrote: answer the console like /r does
            send(from, Bukkit.getConsoleSender(), text);
            return;
        }
        if (target == null) { lang.send(from, "player-not-found", "player", targetName); return; }
        send(from, target, text);
    }

    /** Internal, not API. */
    public void reply(Player from, String text) {
        reply(from, replies.partner(from.getUniqueId()), text);
    }

    /** Internal, not API. */
    public void reply(Player from, UUID partner, String text) {
        if (plugin.refuse(from, Settings.Feature.PRIVATE_MESSAGES)) return;
        Lang lang = plugin.lang();
        if (partner == null) { lang.send(from, "reply-nobody"); return; }
        if (partner.equals(CONSOLE)) { send(from, Bukkit.getConsoleSender(), text); return; }
        Player target = Bukkit.getPlayer(partner);
        if (target == null || !from.canSee(target) && !from.hasPermission("vystormchat.seehidden")) { lang.send(from, "reply-offline"); return; }
        send(from, target, text);
    }

    /** Sends one private message after every check. */
    void send(CommandSender from, CommandSender to, String input) {
        if (plugin.refuse(from, Settings.Feature.PRIVATE_MESSAGES)) return;
        Lang lang = plugin.lang();
        Settings s = plugin.service().settings();
        if (from == to || from instanceof Player a && to instanceof Player b && a.getUniqueId().equals(b.getUniqueId())) {
            lang.send(from, "msg-self");
            return;
        }
        String text = ChatService.clean(input);
        if (text.isEmpty()) { lang.send(from, "usage-msg"); return; }
        if (text.length() > s.maxLength) { lang.send(from, "too-long", "max", s.maxLength); return; }
        Set<PlayerText.Style> styles = EnumSet.noneOf(PlayerText.Style.class);
        boolean linksAllowed = true;
        if (from instanceof Player sender) {
            privacyNotice(sender, s);
            long now = System.currentTimeMillis();
            MuteStore.Mute mute = plugin.mutes().active(sender, now);
            if (mute != null && !(to instanceof ConsoleCommandSender)) {
                ChatService.Denied denied = plugin.service().muted(mute, now);
                lang.send(sender, denied.key(), denied.placeholders());
                return;
            }
            if (to instanceof Player target) {
                boolean ignoreLists = !plugin.off(Settings.Feature.IGNORE);
                Profile own = plugin.profiles().cached(sender.getUniqueId());
                if (ignoreLists && own != null && own.ignores(target.getUniqueId())) { lang.send(sender, "msg-you-ignore", "player", target.getName()); return; }
                Profile theirs = plugin.profiles().cached(target.getUniqueId());
                boolean bypass = sender.hasPermission("vystormchat.msg.bypass");
                if (theirs != null && (theirs.recovery || !bypass && (!theirs.allowMessages() || ignoreLists && theirs.ignores(sender.getUniqueId()) && !sender.hasPermission("vystormchat.ignore.exempt")))) {
                    lang.send(sender, "msg-not-accepted", "player", target.getName());
                    return;
                }
            }
            if (s.enabled(Settings.Feature.PLAYER_FORMATTING)) styles.addAll(PlayerText.Style.of(sender::hasPermission));
            Object screened = plugin.service().screen(sender, text, styles, "msg", sender.getUniqueId() + ":msg:" + to.getName());
            if (screened instanceof ChatService.Denied denied) { lang.send(sender, denied.key(), denied.placeholders()); return; }
            text = (String) screened;
            if (s.emojisEnabled && sender.hasPermission("vystormchat.emoji")) text = Emojis.apply(text, s.emojis);
            linksAllowed = sender.hasPermission("vystormchat.links");
        }
        String plain = PlayerText.plain(text, styles);
        Component body = body(text, styles, linksAllowed, s);
        showPrivateLine(from, to, s.pmTo, body, s, plain);
        showPrivateLine(to, from, s.pmFrom, body, s, plain);
        plugin.recordPrivate(from, to, plain);
        UUID fromId = id(from), toId = id(to);
        if (from instanceof Player sender) plugin.service().accepted(sender, fromId + ":msg:" + to.getName(), "msg", ChatService.clean(input));
        replies.delivered(fromId, toId);
        privacyNotice(to, s);
        boolean newConversation = beginConversation(fromId, toId, System.currentTimeMillis());
        if (to instanceof Player target && newConversation) {
            Profile profile = plugin.profiles().cached(target.getUniqueId());
            if (profile == null || profile.messageSound()) ChatService.play(plugin.core().compat().platform(), target, s.pmSound, s.pmVolume, s.pmPitch);
        }
        Component spy = Formats.render(s.pmSpy, null, Placeholder.unparsed("sender", from.getName()), Placeholder.unparsed("receiver", to.getName()),
                Placeholder.component("message", body));
        if (s.enabled(Settings.Feature.SOCIAL_SPY)) for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff == from || staff == to || !staff.hasPermission("vystormchat.spy")) continue;
            Profile profile = plugin.profiles().cached(staff.getUniqueId());
            if (profile != null && profile.spy()) plugin.core().compat().platform().sendMessage(staff, spy);
        }
        if (s.active(Settings.Feature.PM_LOG)) plugin.chatLog().log("msg", from.getName() + " -> " + to.getName() + ": " + plain);
    }

    boolean beginConversation(UUID from, UUID to, long now) {
        Long previous = conversations.computeIfAbsent(to, id -> new java.util.HashMap<>()).put(from, now);
        conversations.computeIfAbsent(from, id -> new java.util.HashMap<>()).put(to, now);
        return previous == null || now - previous >= 60_000;
    }

    private void showPrivateLine(CommandSender viewer, CommandSender other, String format, Component body, Settings s, String plain) {
        String me = java.util.Objects.requireNonNullElse(plugin.lang().plain(viewer, "pm-me"), "me");
        ChatTabs tabs = plugin.tabs();
        boolean decorate = tabs != null && tabs.decorates() && viewer instanceof Player;
        Component message = localizedBody(body, viewer, s);
        if (decorate) message = tabs.copyable(plugin.lang().language(viewer), message, plain);
        Component line = Formats.render(localizeMe(format), null, Placeholder.unparsed("pm_me", me),
                Placeholder.component("name", name(viewer, other, other)), Placeholder.component("message", message));
        if (decorate && tabs.lineIcons) line = Component.text().append(Component.text(tabs.pmIcon() + " ", net.kyori.adventure.text.format.TextColor.color(0xFF77CC))
                .clickEvent(ChatTabs.writeTo(other.getName()))
                .hoverEvent(HoverEvent.showText(plugin.lang().component(viewer, "tabs.hover-private", "player", other.getName())))).append(line).build();
        if (viewer instanceof Player player && plugin.look() != null) line = plugin.look().withBar(player, net.kyori.adventure.text.format.TextColor.color(0xFF77CC), line);
        plugin.core().compat().platform().sendMessage(viewer, line);
    }

    private Component localizedBody(Component body, CommandSender to, Settings s) {
        return s.linkReplacement.equals("[link removed]") ? body.replaceText(b -> b.matchLiteral("[link removed]").replacement(plugin.lang().component(to, "link-removed"))) : body;
    }

    private static String localizeMe(String format) {
        if (format.equals("<gray>[<white>me</white> <dark_gray>→</dark_gray> <name>]</gray> <white><message>")
                || format.equals("<gray>[<name> <dark_gray>→</dark_gray> <white>me</white>]</gray> <white><message>"))
            return format.replace(">me<", "><pm_me><");
        return format;
    }

    private static UUID id(CommandSender sender) { return sender instanceof Player player ? player.getUniqueId() : CONSOLE; }

    /** The other side's name: hover "click to reply", click puts /vchat msg NAME into the chat field. */
    private Component name(CommandSender viewer, CommandSender other, CommandSender named) {
        Component name = Component.text(named.getName());
        if (!(named instanceof Player)) return name;
        ChatTabs tabs = plugin.tabs();
        // chat tabs: the click selects the private tab of that player, so the next chat message is the answer
        ClickEvent click = tabs != null && tabs.decorates() && tabs.lineActions ? ChatTabs.writeTo(named.getName())
                : ClickEvent.suggestCommand("/vchat msg " + named.getName() + " ");
        return name.hoverEvent(HoverEvent.showText(plugin.lang().component(viewer, "msg-name-hover", "player", named.getName()))).clickEvent(click);
    }

    private Component body(String text, Set<PlayerText.Style> styles, boolean linksAllowed, Settings s) {
        Component body = PlayerText.parse(text, styles);
        if (!s.enabled(Settings.Feature.LINKS)) return body;
        return body.replaceText(TextReplacementConfig.builder().match(Links.LINK).replacement((match, builder) -> {
            String link = Links.trimTrailing(match.group(1));
            if (!linksAllowed && !Links.allowed(link, s.allowedDomains)) return builder;
            Component clickable = Formats.render(s.linkFormat, null, Placeholder.unparsed("link", link)).clickEvent(ClickEvent.openUrl(Links.url(link)));
            String rest = match.group(1).substring(link.length());
            return rest.isEmpty() ? clickable : Component.text().append(clickable).append(Component.text(rest));
        }).build());
    }
}
