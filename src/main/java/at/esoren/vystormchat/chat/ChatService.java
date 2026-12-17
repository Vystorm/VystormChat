package at.esoren.vystormchat.chat;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.alerts.KeywordAlerts;
import at.esoren.vystormchat.discord.DiscordBridge;
import at.esoren.vystormchat.format.Emojis;
import at.esoren.vystormchat.format.internal.Links;
import at.esoren.vystormchat.format.internal.Mentions;
import at.esoren.vystormchat.format.internal.PlayerText;
import at.esoren.vystormchat.integrations.Money;
import at.esoren.vystormchat.moderation.internal.Durations;
import at.esoren.vystormchat.moderation.internal.SpamGuard;
import at.esoren.vystormchat.moderation.internal.WordFilter;
import at.esoren.vystormchat.moderation.storage.MuteStore;
import at.esoren.vystormchat.profile.PlayerState;
import at.esoren.vystormchat.profile.Profile;
import at.esoren.vystormchat.rankings.storage.MessageCounts;
import at.esoren.vystormchat.showcase.Showcase;
import at.esoren.vystormchat.tabs.ChatTabs;

import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * The message pipeline shared by normal chat, channel commands and Core's {@code /vtrade}: mute, write rights,
 * cooldown and slow mode, anti-spam, word and link filter, cost, showcase, mentions and the recipient list. Runs on
 * any thread; the few steps that need the server thread (payment, copying an item) hop over with a time limit.
 * Internal, not API.
 */
public final class ChatService {
    /** Internal, not API. */
    public enum Source { CHAT, COMMAND, CORE_TRADE }

    /** Internal, not API. */
    public sealed interface Outcome permits Denied, Forward, Deliver, Ignored {}

    /** Not sent; {@code key} is a lang key shown to the sender. Internal, not API. */
    public record Denied(String key, Object... placeholders) implements Outcome {}

    /** Accepted for a channel that hands its messages to another plugin's command. */
    record Forward(String command, String text, Runnable accepted, Runnable failed) implements Outcome {}

    /** Internal, not API. */
    public record Deliver(Delivery delivery) implements Outcome {}

    record Ignored() implements Outcome {}

    private final Set<Charge> outstanding = ConcurrentHashMap.newKeySet();

    private final class Charge {
        final Player sender;
        final Money money;
        final double price;
        Charge(Player sender, Money money, double price) {
            this.sender = sender;
            this.money = money;
            this.price = price;
        }
        void refund() {
            if (price > 0) plugin.tasks().now(this::refundOnMain);
        }
        void refundOnMain() {
            if (outstanding.remove(this) && !money.refund(sender, price))
                plugin.getLogger().severe("Could not refund " + price + " to " + sender.getUniqueId());
        }
    }

    private Outcome reserve(Charge charge, Channel channel, Outcome outcome) {
        if (charge.price == 0) return outcome;
        Boolean paid = plugin.onMain(charge.sender, () -> {
            if (!charge.money.has(charge.sender, charge.price) || !charge.money.withdraw(charge.sender, charge.price)) return false;
            outstanding.add(charge);
            return true;
        }, null);
        if (paid == null) return new Denied("busy");
        return paid ? outcome : new Denied("cost-too-poor", "price", charge.money.format(charge.price), "channel", channel.displayName());
    }

    /** Internal, not API. */
    public void refundPending() { for (Charge charge : outstanding) charge.refundOnMain(); }

    void forwarded(Player player, Forward forward) {
        boolean ok = false;
        try { ok = player.isOnline() && player.performCommand(forward.command() + " " + forward.text()); }
        finally { if (ok) forward.accepted().run(); else forward.failed().run(); }
    }

    /** Internal, not API. */
    public static final String SLOW_ALL = "*";

    private final ChatPlugin plugin;
    private final SpamGuard spam = new SpamGuard();
    /** Internal, not API. */
    public final KeywordAlerts keywordAlerts = new KeywordAlerts();
    private final Map<UUID, Map<String, Long>> lastSent = new ConcurrentHashMap<>();
    private record Incident(String sender, String latest, int count) {}
    private final Map<UUID, Incident> incidents = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Long>> unheard = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastMention = new ConcurrentHashMap<>();
    private final Map<String, Integer> slowMode = new ConcurrentHashMap<>();
    private volatile Settings settings;

    /** Internal, not API. */
    public ChatService(ChatPlugin plugin) { this.plugin = plugin; }

    /** Internal, not API. */
    public void configure(Settings settings) {
        this.settings = settings;
        spam.configure(settings.spam);
    }

    /** Internal, not API. */
    public Settings settings() { return settings; }

    /** Internal, not API. */
    public Lang lang() { return plugin.lang(); }

    ChatPlugin plugin() { return plugin; }

    void forget(UUID player) {
        spam.forget(player);
        keywordAlerts.forget(player);
        lastSent.remove(player);
        lastMention.remove(player);
        unheard.remove(player);
    }

    // ------------------------------------------------------------------ slow mode

    /** Seconds between messages for everyone without bypass; {@code channel} null = all channels; 0 = off. Internal, not API. */
    public void slowMode(String channel, int seconds) {
        String key = channel == null ? SLOW_ALL : channel;
        if (seconds <= 0) slowMode.remove(key); else slowMode.put(key, seconds);
    }

    /** Internal, not API. */
    public int slowMode(String channel) {
        Settings s = settings;
        if (s != null && !s.enabled(Settings.Feature.SLOW_MODE)) return 0; // slow-mode.enabled off: the set times wait
        return Math.max(slowMode.getOrDefault(SLOW_ALL, 0), channel == null ? 0 : slowMode.getOrDefault(channel, 0));
    }

    /** Internal, not API. */
    public Map<String, Integer> slowModes() { return Map.copyOf(slowMode); }

    // ------------------------------------------------------------------ pipeline

    /**
     * Checks and prepares one message.
     *
     * Internal, not API.
     *
     * @param candidates everyone who could receive it (the chat event's viewers or all online players)
     */
    public Outcome prepare(Player sender, Channel channel, String input, Source source, Collection<? extends Player> candidates) {
        Settings s = settings;
        if (plugin.recoveryRequired()) return new Denied("chat-failed");
        if (!s.enabled(Settings.Feature.CHAT)) return new Denied("feature-off");
        long now = System.currentTimeMillis();
        UUID id = sender.getUniqueId();
        MuteStore.Mute mute = plugin.mutes().active(sender, now);
        if (mute != null) return muted(mute, now);

        PlayerState state = plugin.states().get(id);
        if (state == null) state = plugin.onMain(sender, () -> plugin.states().join(sender), null);
        if (state == null) return new Denied("busy");
        if (channel == null) return new Denied("choose-focus");
        // a channel switched off by family-links names the switch (released behaviour, the admin needs to find it)
        if (!s.enabled(Settings.Feature.FAMILY_LINKS) && familyLink(channel))
            return new Denied("feature-needs", "switch", Settings.Feature.FAMILY_LINKS.path, "name", plugin.lang().plain(sender, Settings.Feature.FAMILY_LINKS.label()));
        String problem = writeProblem(channel, state, sender);
        if (problem != null) return new Denied(problem, "channel", channel.displayName());
        String text = clean(input);
        if (text.isEmpty()) return new Ignored();
        if (text.length() > s.maxLength) return new Denied("too-long", "max", s.maxLength);

        if (!sender.hasPermission("vystormchat.bypass.cooldown")) {
            int wait = Math.max(channel.cooldownSeconds(), slowMode(channel.id()));
            Long last = lastSent.getOrDefault(id, Map.of()).get(channel.id());
            if (wait > 0 && last != null && now - last < wait * 1000L)
                return new Denied(slowMode(channel.id()) >= wait && slowMode(channel.id()) > 0 ? "slow-mode-wait" : "cooldown",
                        "time", Durations.format(wait * 1000L - (now - last)));
        }

        Set<PlayerText.Style> styles = EnumSet.noneOf(PlayerText.Style.class);
        if (s.enabled(Settings.Feature.PLAYER_FORMATTING)) styles.addAll(PlayerText.Style.of(sender::hasPermission));
        Object screened = screen(sender, text, styles, channel.id(), id.toString());
        if (screened instanceof Denied denied) return denied;
        text = (String) screened;
        if (s.emojisEnabled && sender.hasPermission("vystormchat.emoji")) text = Emojis.apply(text, s.emojis);
        boolean linksAllowed = sender.hasPermission("vystormchat.links");

        boolean forward = !channel.forwardCommand().isEmpty();
        String lower = text.toLowerCase(Locale.ROOT);
        boolean item = !forward && s.showcaseEnabled && containsAny(lower, s.itemTokens) && sender.hasPermission("vystormchat.showcase.item");
        boolean inventory = !forward && s.showcaseEnabled && containsAny(lower, s.inventoryTokens) && sender.hasPermission("vystormchat.showcase.inventory");
        boolean position = !forward && s.showcaseEnabled && containsAny(lower, s.positionTokens) && sender.hasPermission("vystormchat.showcase.position");
        DiscordBridge bridge = plugin.discord();
        String destination = forward || bridge == null ? null : bridge.outboundRoute(channel);
        if (destination != null) {
            Profile profile = plugin.profiles().cached(id);
            if (profile == null || profile.recovery) return new Denied("busy");
            if (profile.firstDiscordPost(channel.id(), destination)) return new Denied("discord-outbound");
        }
        Money money = plugin.hooks().money();
        if (channel.cost() > 0 && money == null && s.enabled(Settings.Feature.PAID_CHANNELS)
                && !s.enabled(Settings.Feature.FREE_FALLBACK) && !sender.hasPermission("vystormchat.bypass.cost"))
            return new Denied("channel-unavailable");
        double cost = cost(channel, sender, money);
        Showcase.Snapshot snapshot = item || inventory || position
                ? plugin.onMain(sender, () -> plugin.showcase().take(sender, item, inventory, position), null) : Showcase.Snapshot.NONE;
        if (snapshot == null) return new Denied("busy");

        String original = clean(input);
        Runnable accepted = () -> {
            accepted(sender, id.toString(), channel.id(), original);
            lastSent.computeIfAbsent(id, key -> new ConcurrentHashMap<>()).put(channel.id(), System.currentTimeMillis());
        };
        Charge charge = new Charge(sender, money, cost);
        Runnable completed = () -> { outstanding.remove(charge); accepted.run(); };
        if (forward) return reserve(charge, channel, new Forward(channel.forwardCommand(), text, completed, charge::refund));

        String plain = PlayerText.plain(text, styles);
        List<Mentions.Hit> hits = s.mentionsEnabled && sender.hasPermission("vystormchat.mention")
                ? Mentions.find(plain, plugin.states().names(), s.mentionsPlainNames, sender.hasPermission("vystormchat.mention.everyone"))
                : List.of();

        Map<UUID, Visibility.Reach> reach = new HashMap<>();
        boolean exempt = sender.hasPermission("vystormchat.ignore.exempt");
        for (Player viewer : candidates) {
            PlayerState viewerState = plugin.states().get(viewer.getUniqueId());
            if (viewerState == null) continue;
            Profile profile = plugin.profiles().cached(viewer.getUniqueId());
            boolean listening = listens(s, profile, channel);
            boolean ignoring = profile != null && profile.recovery || !exempt && s.ignoreEnabled && profile != null && profile.ignores(id);
            boolean spying = s.enabled(Settings.Feature.SOCIAL_SPY) && profile != null && profile.spy() && viewer.hasPermission("vystormchat.spy");
            Visibility.Reach result = Visibility.reach(channel, state, viewerState, viewer::hasPermission, listening, ignoring, spying);
            if (result != Visibility.Reach.NONE) reach.put(viewer.getUniqueId(), result);
        }
        reach.put(id, Visibility.Reach.NORMAL);
        Delivery created = new Delivery(this, sender, state, channel, text, plain, Set.copyOf(styles), linksAllowed, snapshot, hits, reach);
        ChatTabs tabs = plugin.tabs();
        if (tabs != null && tabs.active() && tabs.filter) {
            Set<String> keys = tabs.keys(channel);
            Set<UUID> hidden = new java.util.HashSet<>();
            for (Map.Entry<UUID, Visibility.Reach> entry : reach.entrySet())
                if (entry.getValue() == Visibility.Reach.NORMAL && !entry.getKey().equals(id) && tabs.hides(entry.getKey(), keys, false, created.mentions(entry.getKey())))
                    hidden.add(entry.getKey());
            created.tabHidden = Set.copyOf(hidden);
        }
        created.accepted = completed;
        created.failed = charge::refund;
        return reserve(charge, channel, new Deliver(created));
    }

    /**
     * Spam, word and link checks for text outside channels (private messages). Returns the text to send (maybe
     * censored; {@code styles} cleared when formatting hid a filtered word) or a {@link Denied}.
     * Internal, not API.
     */
    public Object screen(Player sender, String text, Set<PlayerText.Style> styles, String context, String spamKey) {
        Settings s = settings;
        if (!sender.hasPermission("vystormchat.bypass.spam")) {
            SpamGuard.Result result = spam.inspect(spamKey, context, text, System.currentTimeMillis());
            if (result.blocked()) {
                if (!context.equals("msg") || s.active(Settings.Feature.PM_LOG)) plugin.chatLog().log("blocked:spam", sender.getName() + " (" + context + "): " + text);
                return new Denied("spam-" + result.verdict().name().toLowerCase(Locale.ROOT), "time", Durations.format(result.waitMillis()));
            }
            text = result.text();
        }
        if (!sender.hasPermission("vystormchat.bypass.filter") && !s.filter.empty()) {
            String plainNow = PlayerText.plain(text, styles);
            WordFilter.Result raw = s.filter.apply(text);
            WordFilter.Result shown = plainNow.equals(text) ? raw : s.filter.apply(plainNow);
            if (raw.matched() || shown.matched()) {
                if (!context.equals("msg") || s.active(Settings.Feature.PM_LOG)) plugin.chatLog().log("filter", sender.getName() + " (" + context + "): " + text);
                if (s.filterAction == Settings.FilterAction.BLOCK) {
                    if (s.notifyStaffOnBlock) blocked(sender, plainNow);
                    return new Denied("filter-blocked");
                }
                if (shown.matched() && !plainNow.equals(text)) { text = shown.text(); styles.clear(); }
                else text = raw.text();
            }
        }
        if (s.enabled(Settings.Feature.LINKS) && !sender.hasPermission("vystormchat.links")) {
            String censored = Links.censor(text, s.allowedDomains, s.linkReplacement);
            if (censored != null) {
                if (s.linkAction == Settings.FilterAction.BLOCK) return new Denied("link-blocked");
                text = censored;
            }
        }
        return text;
    }

    /** Effective Vault charge for this sender. Internal, not API. */
    public double cost(Channel channel, Player sender, Money money) {
        return channel.cost() > 0 && money != null && settings.enabled(Settings.Feature.PAID_CHANNELS) && !sender.hasPermission("vystormchat.bypass.cost") ? channel.cost() : 0;
    }

    /** Internal, not API. */
    public String writeProblem(Channel channel, PlayerState state, Player sender) {
        if ((!settings.enabled(Settings.Feature.FAMILY_LINKS) && familyLink(channel))
                || (!settings.enabled(Settings.Feature.CHANNEL_CHOICE) && channel.leavable() && !channel.autoJoin()))
            return "channel-unavailable";
        if (state == null) return "busy";
        return Visibility.writeProblem(channel, state, sender::hasPermission);
    }

    /** Internal, not API. */
    public static boolean familyLink(Channel channel) {
        return channel.scope().group() || channel.scope() == Channel.Scope.REGION || !channel.forwardCommand().isEmpty();
    }

    /**
     * Whether a viewer receives a channel: their own choice, or with channel-choice.enabled off the channel's default
     * (auto-join channels for everyone, opt-in channels for nobody).
     * Internal, not API.
     */
    public static boolean listens(Settings s, Profile profile, Channel channel) {
        if (!s.enabled(Settings.Feature.CHANNEL_CHOICE)) return !channel.leavable() || channel.autoJoin();
        return profile == null || profile.listening(channel);
    }

    /** Internal, not API. */
    public void accepted(Player sender, String key, String context, String input) {
        if (!sender.hasPermission("vystormchat.bypass.spam"))
            spam.accepted(key, context, spam.transform(input), System.currentTimeMillis());
    }

    static boolean containsAny(String lower, Set<String> tokens) {
        for (String token : tokens) if (lower.contains(token)) return true;
        return false;
    }

    /** Control characters removed, spaces trimmed. Internal, not API. */
    public static String clean(String input) {
        if (input == null) return "";
        StringBuilder out = new StringBuilder(input.length());
        input.codePoints().filter(cp -> !Character.isISOControl(cp)).forEach(out::appendCodePoint);
        return out.toString().strip();
    }

    /** Internal, not API. */
    public Denied muted(MuteStore.Mute mute, long now) {
        String reason = mute.reason().isBlank() ? "-" : mute.reason();
        return mute.permanent() ? new Denied("muted-permanent", "reason", reason)
                : new Denied("muted", "time", Durations.format(mute.remaining(now)), "reason", reason);
    }

    /** Sends a prepared message as system messages (commands, /vtrade); server thread. */
    void deliver(Delivery delivery) { deliver(delivery, settings.consoleLog); }

    void deliver(Delivery delivery, boolean console) {
        boolean delivered = false;
        try {
            for (UUID id : delivery.reach.keySet()) {
                if (delivery.tabHidden.contains(id)) continue; // the selected chat tab hides it (still counted as unread)
                Player player = Bukkit.getPlayer(id);
                if (player != null) {
                    plugin.core().compat().platform().sendMessage(player, delivery.render(player));
                    delivered = true;
                }
            }
            if (console) {
                plugin.core().compat().platform().sendMessage(Bukkit.getConsoleSender(), delivery.render(Bukkit.getConsoleSender()));
                delivered = true;
            }
        } catch (RuntimeException | LinkageError failure) {
            delivery.failed.run();
            throw failure;
        }
        if (delivered) after(delivery); else delivery.failed.run();
    }

    /** Log, mention sounds and the "nobody heard you" hint. Any thread. Internal, not API. */
    public void after(Delivery delivery) {
        delivery.accepted.run();
        Settings s = settings;
        plugin.chatLog().log(delivery.channel.id(), delivery.sender.getName() + ": " + delivery.plain);
        // ranking chat:messages: one more for the sender, public channels only (MessageCounts.counts)
        MessageCounts counts = plugin.messageCounts();
        if (counts != null && s.enabled(Settings.Feature.RANKINGS)) counts.count(delivery.sender.getUniqueId(), delivery.sender.getName(), delivery.channel);
        keywordAlerts.after(plugin, delivery);
        plugin.recordHistory(delivery);
        if (plugin.bubbles() != null) plugin.bubbles().after(delivery);
        // Discord bridge: only queues (mapped global channels only; mutes and filters already ran)
        DiscordBridge discord = plugin.discord();
        if (discord != null) discord.chat(delivery.channel, delivery.sender.getUniqueId(), delivery.sender.getName(), delivery.discordText());
        UUID sender = delivery.sender.getUniqueId();
        if (!delivery.hits.isEmpty()) {
            long now = System.currentTimeMillis();
            List<UUID> targets = new ArrayList<>();
            for (UUID id : delivery.reach.keySet()) if (delivery.mentions(id)) targets.add(id);
            // Folia: each mentioned player gets his sound and action bar on his own thread
            for (UUID id : targets) {
                Player target = Bukkit.getPlayer(id);
                if (target == null) continue;
                plugin.tasks().entity(target, () -> {
                    Profile profile = plugin.profiles().cached(id);
                    Long last = lastMention.get(id);
                    if (last != null && now - last < s.mentionCooldownMillis) return;
                    lastMention.put(id, now);
                    if (profile == null || profile.mentionSound()) play(plugin.core().compat().platform(), target, s.mentionSound, s.mentionVolume, s.mentionPitch);
                    if (s.mentionActionBar && (profile == null || profile.mentionBar())) lang().actionBar(target, "mentioned-by", "player", delivery.sender.getName(), "channel", delivery.channel.label(lang(), lang().language(target)));
                });
            }
        }
        if (s.notifyNobodyHeard && delivery.channel.scope() != Channel.Scope.GLOBAL
                && unheardHint(sender, delivery.channel.id(), delivery.listeners().isEmpty(), System.currentTimeMillis())) {
            plugin.tasks().entityLater(delivery.sender, 1L, () -> {
                if (delivery.sender.isOnline()) lang().send(delivery.sender, "nobody-heard", "channel",
                        delivery.channel.label(lang(), lang().language(delivery.sender)));
            });
        }
    }

    /** Internal, not API. */
    public boolean unheardHint(UUID sender, String channel, boolean empty, long now) {
        var channels = unheard.computeIfAbsent(sender, key -> new ConcurrentHashMap<>());
        synchronized (channels) {
            if (!empty) { channels.remove(channel); return false; }
            Long previous = channels.get(channel);
            if (previous != null && now - previous < 60_000) return false;
            channels.put(channel, now);
            return true;
        }
    }

    /** Internal, not API. */
    public static void play(Vystorm.vystorm_core.compat.PlatformCompatInterface platform, Player player, String sound, float volume, float pitch) {
        if (sound == null || sound.isBlank()) return;
        try {
            platform.playSound(player, Sound.sound(Key.key(sound.toLowerCase(Locale.ROOT)), Sound.Source.PLAYER, volume, pitch));
        } catch (RuntimeException invalid) {
            // wrong sound name in the config: stay quiet
        }
    }

    /** Wraps a line for the Vystorm client chat tabs when the channel asks for it. Internal, not API. */
    public Component clientTab(Channel channel, Component line) {
        if (!settings.clientTabs || channel.clientTab().equals("none")) return line;
        try {
            return plugin.core().message().channels().tag(
                    Vystorm.vystorm_core.chat.ChatChannels.Channel.valueOf(channel.clientTab().toUpperCase(Locale.ROOT)), line);
        } catch (RuntimeException unsupported) {
            return line;
        }
    }

    /** Clickable coordinates through Core's chat actions (teleport only with Core's teleport permission). */
    Component position(Location location) {
        try {
            return plugin.core().message().chat().location(location);
        } catch (RuntimeException unavailable) {
            return Component.text("[" + location.getWorld().getName() + " " + location.getBlockX() + " " + location.getBlockY() + " " + location.getBlockZ() + "]", NamedTextColor.AQUA);
        }
    }

    /** The hover card on a player's name, in the viewer's language. Internal, not API. */
    public Component hoverCard(String language, PlayerState state, boolean pm) {
        Lang lang = lang();
        List<Component> lines = new ArrayList<>();
        for (String entry : settings.hoverCard) {
            switch (entry) {
                case "name" -> lines.add(lang.component(language, "hover-card.name", "name", state.displayName(), "player", state.name()));
                case "rank" -> { if (!state.group().isEmpty()) lines.add(lang.component(language, "hover-card.rank", "rank", state.group())); }
                case "world" -> { if (state.worldName() != null) lines.add(lang.component(language, "hover-card.world", "world", state.worldName())); }
                case "playtime" -> lines.add(lang.component(language, "hover-card.playtime", "time", Durations.playtime(state.playTicks())));
                case "party" -> { if (state.partyName() != null) lines.add(lang.component(language, "hover-card.party", "party", state.partyName())); }
                case "city" -> { if (state.cityName() != null) lines.add(lang.component(language, "hover-card.city", "city", state.cityName())); }
                case "faction" -> { if (state.factionName() != null) lines.add(lang.component(language, "hover-card.faction", "faction", state.factionName())); }
                case "click" -> { if (pm) lines.add(lang.component(language, "hover-card.click", "player", state.name())); }
                default -> { /* unknown entry: skipped */ }
            }
        }
        return Component.join(JoinConfiguration.newlines(), lines);
    }

    private void blocked(Player sender, String text) {
        UUID id = sender.getUniqueId();
        latestIncident.put(id, new Incident(sender.getName(), text, 1));
        Incident incident = incidents.compute(id, (key, previous) ->
                new Incident(sender.getName(), text, previous == null ? 1 : previous.count() + 1));
        if (incident.count() != 1) return;
        plugin.tasks().later(100L, () -> {
            Incident batch = incidents.remove(id);
            if (batch == null) return;
            Incident sample = latestIncident.get(id);
            notifyStaff("filter-summary", "player", batch.sender(), "count", batch.count(), "command", "/vchat incident " + id);
            plugin.tasks().later(1200L, () -> latestIncident.computeIfPresent(id, (k, v) -> v == sample ? null : v));
        });
    }

    private final Map<UUID, Incident> latestIncident = new ConcurrentHashMap<>();
    /** Internal, not API. */
    public void incident(org.bukkit.command.CommandSender viewer, UUID id) {
        if (!viewer.hasPermission("vystormchat.notify")) return;
        Incident recent = latestIncident.get(id);
        if (recent == null) lang().send(viewer, "panel.stale");
        else lang().send(viewer, "staff-filter-blocked", "player", recent.sender(), "message", recent.latest());
    }

    /** Tells online staff (vystormchat.notify) and the console. */
    void notifyStaff(String key, Object... placeholders) {
        plugin.tasks().now(() -> {
            for (Player player : Bukkit.getOnlinePlayers()) if (player.hasPermission("vystormchat.notify")) lang().send(player, key, placeholders);
            lang().send(Bukkit.getConsoleSender(), key, placeholders);
        });
    }
}
