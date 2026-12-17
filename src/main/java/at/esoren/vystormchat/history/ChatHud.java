package at.esoren.vystormchat.history;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.profile.PlayerState;
import at.esoren.vystormchat.profile.Profile;
import at.esoren.vystormchat.tabs.ChatTabs;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.screen.HudCard;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

/**
 * The chat HUD (1.24.0): the newest chat lines and the channel tabs with unread counts in Core's HUD corner window
 * (top right, drawn by the Core resource pack). It is an addition to the vanilla chat, which stays as it is. The window
 * holds three rows of plain text: tabs, then the last one or two lines. It fades some seconds after the last message.
 * Core redraws the window in place, so nothing flickers. Without the pack Core shows nothing. Server thread only.
 *
 * <p>Switches: {@code chat-hud.enabled} (on by default since 1.27.0) and the per-player toggle in /vsettings.
 * Internal, not API.
 */
public final class ChatHud {
    static final String CAPABILITY = "hud-window";

    /** One tab: a short channel name, its unread count and whether it is the channel the player writes in. */
    record Tab(String label, int unread, boolean focused) {}

    /** The three rows of the window; {@code older} is empty when only one line is shown. */
    record View(String title, String value, String older, String newest, boolean highlight) {}

    private final ChatPlugin plugin;
    private final Set<UUID> shown = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile int lines = 2, fadeSeconds = 8;
    private volatile boolean showTabs = true, available = true, failed;
    /** Core 0.82.0+: the HUD is a tile of Core's HUD dock instead of the single corner window. */
    private ChatDock dock;

    /** Internal, not API. */
    public ChatHud(ChatPlugin plugin) { this.plugin = plugin; }

    /** Internal, not API. */
    public void configure(ConfigurationSection section) {
        lines = section == null ? 2 : Math.clamp(section.getInt("lines", 2), 1, 2);
        fadeSeconds = section == null ? 8 : Math.clamp(section.getInt("fade-seconds", 8), 2, 60);
        showTabs = section == null || section.getBoolean("tabs", true);
        try { available = CoreApi.has(CAPABILITY); } catch (RuntimeException | LinkageError older) { available = false; }
        boolean docked;
        try { docked = CoreApi.has(ChatDock.CAPABILITY); } catch (RuntimeException | LinkageError older) { docked = false; }
        if (docked && dock == null) {
            try { dock = new ChatDock(plugin, this); }
            catch (RuntimeException | LinkageError unavailable) { plugin.getLogger().log(Level.WARNING, "Core's HUD dock is not usable; the chat HUD uses the corner window", unavailable); }
        } else if (dock != null) {
            dock.reconfigure();
        }
    }

    int fadeSeconds() { return fadeSeconds; }

    private int blinkTick;

    /** The chat tabs changed for this player: the dock tile redraws. Server thread. */
    void refresh(Player player) {
        if (dock != null && !failed) dock.update(player);
    }

    int lines() { return lines; }

    boolean showTabs() { return showTabs; }

    /** Every 5 ticks. Internal, not API. */
    public void tick() {
        ChatService service = plugin.service();
        if (service == null) return;
        if (dock != null) { tickDocked(service); return; }
        if (failed || !available || !service.settings().active(Settings.Feature.CHAT_HUD)) {
            if (!shown.isEmpty()) hideAll();
            return;
        }
        long now = System.currentTimeMillis();
        // Folia: each player's window is drawn on his own thread
        plugin.tasks().eachPlayer(player -> {
            if (failed) return;
            UUID id = player.getUniqueId();
            Profile profile = plugin.profiles().cached(id);
            if (profile == null || !profile.hud()) {
                if (shown.remove(id)) hide(player);
                return;
            }
            if (!plugin.history().takeChanged(id)) return;
            long ticks = ChatHistory.remainingTicks(plugin.history().lastAt(id), now, fadeSeconds);
            if (ticks <= 0) {
                if (shown.remove(id)) hide(player);
                return;
            }
            View view = view(player, profile);
            HudCard card = card(view);
            try {
                plugin.core().gui().huds().of(plugin.owner()).show(player, card, (int) Math.min(ticks, Integer.MAX_VALUE));
                shown.add(id);
            } catch (RuntimeException | LinkageError unavailable) {
                failed = true;
                plugin.getLogger().log(Level.WARNING, "The chat HUD needs Vystorm Core's HUD corner window; it stays off", unavailable);
            }
        });
    }

    /** Dock mode: Core asks {@link ChatDock#view} again only after a change or when the fade time ran out. */
    private void tickDocked(ChatService service) {
        boolean active = !failed && service.settings().active(Settings.Feature.CHAT_HUD);
        try { dock.active(active); }
        catch (RuntimeException | LinkageError unavailable) {
            failed = true;
            plugin.getLogger().log(Level.WARNING, "The chat HUD could not join Core's HUD dock; it stays off", unavailable);
            return;
        }
        if (!active) { shown.clear(); return; }
        long now = System.currentTimeMillis();
        ChatTabs tabs = plugin.tabs();
        boolean blinkNow = tabs != null && tabs.blink && (++blinkTick % 2 == 0);
        plugin.tasks().eachPlayer(player -> {
            UUID id = player.getUniqueId();
            if (plugin.history().takeChanged(id)) { shown.add(id); dock.update(player); return; }
            // blinking tabs: the tile is drawn again every 10 ticks with the other colour (one boss bar title packet)
            if (blinkNow && tabs.blinking(id)) { shown.add(id); dock.update(player); return; }
            if (shown.contains(id) && ChatHistory.remainingTicks(plugin.history().lastAt(id), now, fadeSeconds) <= 0) {
                shown.remove(id);
                dock.update(player);
            }
        });
    }

    static HudCard card(View view) {
        return new HudCard(null, view.title(), view.value(), -1, HudCard.Accent.GOLD, view.older().isEmpty() ? view.newest() : view.older(),
                view.older().isEmpty() ? null : view.newest(), view.highlight());
    }

    private View view(Player player, Profile profile) {
        UUID id = player.getUniqueId();
        Settings settings = plugin.service().settings();
        Channel focus = plugin.focus(player);
        String language = plugin.lang().language(player);
        List<Tab> tabs = new ArrayList<>();
        for (Channel channel : channels(plugin, player)) {
            tabs.add(new Tab(HudText.shortName(channel.label(plugin.lang(), language), 4), plugin.history().unread(id, channel.id()), channel.equals(focus)));
        }
        int pm = plugin.history().unread(id, ChatHistory.PM);
        if (pm > 0) tabs.add(new Tab(pmLabel(player), pm, false));
        Function<String, String> labels = channelId -> {
            if (ChatHistory.PM.equals(channelId)) return pmLabel(player);
            Channel channel = settings.channel(channelId);
            return channel == null ? channelId : HudText.shortName(channel.label(plugin.lang(), language), 4);
        };
        return compose(showTabs ? tabs : List.of(), plugin.history().recent(id, lines), lines, labels);
    }

    private String pmLabel(Player player) {
        String text = plugin.lang().plain(player, "hud.pm");
        return text == null || text.isBlank() ? "PM" : text;
    }

    /** Channels the player can read right now: permitted, joined, and groups they belong to. Internal, not API. */
    public static List<Channel> channels(ChatPlugin plugin, Player player) {
        List<Channel> out = new ArrayList<>();
        Profile profile = plugin.profiles().cached(player.getUniqueId());
        PlayerState state = plugin.states().get(player.getUniqueId());
        Settings settings = plugin.service().settings();
        for (Channel channel : settings.channels.values()) {
            if (!channel.readable(player::hasPermission) || !ChatService.listens(settings, profile, channel)) continue;
            if (channel.scope().group() && (state == null || state.groupOf(channel.scope()) == null)) continue;
            out.add(channel);
        }
        return out;
    }

    /**
     * Builds the rows. {@code newestFirst} are the last lines; the newest is the bottom row like in a chat box.
     * Pure, so the layout is tested without a server.
     */
    static View compose(List<Tab> tabs, List<ChatHistory.Entry> newestFirst, int lines, Function<String, String> labels) {
        int total = 0;
        for (Tab tab : tabs) total += tab.unread();
        String value = total > 0 ? "+" + total : "";
        int budget = HudText.ROW - (value.isEmpty() ? 0 : HudText.width(value) + 8);
        List<Tab> shown = new ArrayList<>(tabs);
        String joined = tabLine(shown);
        // too wide: idle tabs (nothing unread, not the focus) go first, from the end, so unread counts stay visible
        for (int i = shown.size() - 1; i >= 0 && HudText.width(joined) > budget; i--) {
            if (shown.get(i).unread() == 0 && !shown.get(i).focused()) { shown.remove(i); joined = tabLine(shown); }
        }
        StringBuilder title = new StringBuilder(joined);
        int count = Math.min(Math.max(1, lines), newestFirst.size());
        String newest = count == 0 ? "" : line(newestFirst.get(0), labels);
        String older = count >= 2 ? line(newestFirst.get(1), labels) : "";
        boolean highlight = !newestFirst.isEmpty() && newestFirst.get(0).mention();
        return new View(HudText.fit(title.toString(), budget), value, older.isEmpty() ? "" : HudText.fit(older, HudText.ROW),
                HudText.fit(newest, HudText.ROW), highlight);
    }

    private static String tabLine(List<Tab> tabs) {
        StringBuilder out = new StringBuilder();
        for (Tab tab : tabs) {
            String piece = (tab.focused() ? "[" + tab.label() + "]" : tab.label()) + (tab.unread() > 0 ? " " + tab.unread() : "");
            out.append(out.isEmpty() ? "" : "  ").append(piece);
        }
        return out.toString();
    }

    static String line(ChatHistory.Entry entry, Function<String, String> labels) {
        String prefix = entry.pm() ? labels.apply(ChatHistory.PM) + (entry.own() ? " > " : " ") : "[" + labels.apply(entry.channel()) + "] ";
        return (entry.mention() ? "@ " : "") + prefix + entry.name() + ": " + entry.text();
    }

    /** Internal, not API. */
    public void hide(Player player) {
        if (dock != null) { dock.update(player); return; }
        try { plugin.core().gui().huds().of(plugin.owner()).hide(player); }
        catch (RuntimeException | LinkageError ignored) { /* no HUD to hide */ }
    }

    /** Internal, not API. */
    public void hideAll() {
        if (dock != null) {
            try { dock.active(false); } catch (RuntimeException | LinkageError ignored) { }
            shown.clear();
            return;
        }
        for (UUID id : shown) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) plugin.tasks().runFor(player, () -> hide(player));
        }
        shown.clear();
    }

    void forget(UUID player) { shown.remove(player); }
}
