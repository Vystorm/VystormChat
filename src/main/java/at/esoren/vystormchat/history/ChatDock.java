package at.esoren.vystormchat.history;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.profile.Profile;
import at.esoren.vystormchat.tabs.ChatTabs;
import at.esoren.vystormchat.tabs.TabBook;

import Vystorm.vystorm_core.hub.HubTab;
import Vystorm.vystorm_core.screen.Dock;
import Vystorm.vystorm_core.screen.DockColor;
import Vystorm.vystorm_core.screen.DockLine;
import Vystorm.vystorm_core.screen.DockTile;
import Vystorm.vystorm_core.screen.DockView;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.entity.Player;

/**
 * The chat HUD as a tile of Core's HUD dock (Core 0.82.0+, capability {@code hud-dock}): channel tabs in their channel
 * colours with unread counts, the newest lines with a coloured channel prefix, gold panel on a mention. Pinned by
 * default on the right; players move or remove it in the hub (the pin/X of the Chat tab or Core's HUD tab). An empty
 * view (faded, switched off) frees the slots. Only loaded when Core has the dock, so older Cores never see these
 * classes. Server thread only.
 * Internal, not API.
 */
public final class ChatDock {
    static final String CAPABILITY = "hud-dock";
    static final String TILE = "hud", TAB = "chat";

    /** One tab: short channel name, its colour, unread count, focus. Internal, not API. */
    public record Tab(String label, DockColor colour, int unread, boolean focused) {}

    /** One message row: channel or PM prefix, name and text. */
    record Line(String prefix, DockColor prefixColour, String name, String text, boolean mention) {}

    private final ChatPlugin plugin;
    private final ChatHud hud;
    private final Dock dock;
    private boolean registered;

    ChatDock(ChatPlugin plugin, ChatHud hud) {
        this.plugin = plugin;
        this.hud = hud;
        this.dock = plugin.core().gui().dock().of(plugin.owner());
    }

    /** Registers or removes the tile and the hub tab with the server switch. */
    void active(boolean on) {
        if (on == registered) return;
        if (on) {
            int rows = (hud.showTabs() ? 1 : 0) + hud.lines();
            dock.register(DockTile.of(TILE, Component.text(plugin.lang().plain((Player) null, "hud.tab")), (rows + 1) / 2)
                    .pinned().inHubTab(TAB), this::view);
            try {
                plugin.core().gui().hub().tab(plugin.owner(), HubTab.localized(TAB, p -> Component.text(plugin.lang().plain(p, "hud.tab")), 40,
                        p -> true, (canvas, p) -> hubTab(canvas, p)));
            } catch (RuntimeException | LinkageError noHub) { /* the HUD tab of Core still lists the tile */ }
        } else {
            dock.unregister(TILE);
            try { plugin.core().gui().hub().removeTab(plugin.owner(), TAB); } catch (RuntimeException | LinkageError noHub) { }
        }
        registered = on;
    }

    /** Lines or settings changed: register again with the new height. */
    void reconfigure() {
        if (!registered) return;
        active(false);
        active(true);
    }

    void update(Player player) { dock.update(player, TILE); }

    DockView view(Player player) {
        UUID id = player.getUniqueId();
        Profile profile = plugin.profiles().cached(id);
        ChatService service = plugin.service();
        if (profile == null || !profile.hud() || service == null || !service.settings().active(Settings.Feature.CHAT_HUD)) return DockView.EMPTY;
        ChatTabs chatTabs = plugin.tabs();
        boolean tabbed = chatTabs != null && chatTabs.active();
        // with chat tabs a tile with blinking tabs stays until they are read
        if (ChatHistory.remainingTicks(plugin.history().lastAt(id), System.currentTimeMillis(), hud.fadeSeconds()) <= 0
                && !(tabbed && chatTabs.blinking(id))) return DockView.EMPTY;
        Settings settings = service.settings();
        Channel focus = plugin.focus(player);
        String language = plugin.lang().language(player);
        List<Tab> tabs = new ArrayList<>();
        if (hud.showTabs() && tabbed) {
            boolean on = (System.currentTimeMillis() / 500) % 2 == 0;
            for (ChatTabs.Tab tab : chatTabs.tabs(player)) tabs.add(mirror(tab, on, chatTabs.blink));
        } else if (hud.showTabs()) {
            for (Channel channel : ChatHud.channels(plugin, player))
                tabs.add(new Tab(HudText.shortName(channel.label(plugin.lang(), language), 4), colour(channel.color()),
                        plugin.history().unread(id, channel.id()), channel.equals(focus)));
            int pm = plugin.history().unread(id, ChatHistory.PM);
            if (pm > 0) tabs.add(new Tab(pmLabel(player), DockColor.PINK, pm, false));
        }
        List<Line> lines = new ArrayList<>();
        for (ChatHistory.Entry entry : plugin.history().recent(id, hud.lines())) {
            if (entry.pm()) {
                lines.add(new Line(pmLabel(player) + (entry.own() ? " > " : " "), DockColor.PINK, entry.name(), entry.text(), entry.mention()));
            } else {
                Channel channel = settings.channel(entry.channel());
                String label = channel == null ? entry.channel() : HudText.shortName(channel.label(plugin.lang(), language), 4);
                lines.add(new Line("[" + label + "] ", channel == null ? DockColor.MUTED : colour(channel.color()), entry.name(), entry.text(), entry.mention()));
            }
        }
        return compose(tabs, lines, hud.showTabs());
    }

    /** Rows: tabs (idle ones dropped first when too wide) with "+N", then the lines oldest first. Pure. */
    static DockView compose(List<Tab> tabs, List<Line> newestFirst, boolean showTabs) {
        List<DockLine> rows = new ArrayList<>();
        if (showTabs) {
            int total = 0;
            for (Tab tab : tabs) total += tab.unread();
            String value = total > 0 ? "+" + total : "";
            int budget = 150 - (value.isEmpty() ? 0 : HudText.width(value) + 6);
            List<Tab> shown = new ArrayList<>(tabs);
            for (int i = shown.size() - 1; i >= 0 && width(shown) > budget; i--)
                if (shown.get(i).unread() == 0 && !shown.get(i).focused()) shown.remove(i);
            DockLine row = DockLine.empty();
            boolean first = true;
            for (Tab tab : shown) {
                row = row.then((first ? "" : "  ") + (tab.focused() ? "[" + tab.label() + "]" : tab.label()), tab.colour());
                if (tab.unread() > 0) row = row.then(" " + tab.unread(), DockColor.GOLD);
                first = false;
            }
            if (!value.isEmpty()) row = row.right(value, DockColor.GOLD);
            rows.add(row);
        }
        for (int i = newestFirst.size() - 1; i >= 0; i--) {
            Line line = newestFirst.get(i);
            DockLine row = line.mention() ? DockLine.text("@ ", DockColor.GOLD) : DockLine.empty();
            rows.add(row.then(line.prefix(), line.prefixColour()).then(line.name() + ": ", line.mention() ? DockColor.GOLD : DockColor.TEXT)
                    .then(line.text(), DockColor.TEXT));
        }
        if (newestFirst.isEmpty()) return DockView.EMPTY;
        DockView view = DockView.of(rows);
        return newestFirst.getFirst().mention() ? view.highlighted() : view;
    }

    /** A chat tab as dock tab: short label, its colour; unread tabs alternate with white (mentions with red). Pure. Internal, not API. */
    public static Tab mirror(ChatTabs.Tab tab, boolean phase, boolean blink) {
        DockColor base = DockColor.nearest(tab.colour().value());
        DockColor colour = switch (tab.mark()) {
            case MENTION -> blink && phase ? DockColor.RED : DockColor.ORANGE;
            case UNREAD -> blink && phase ? DockColor.WHITE : DockColor.GOLD;
            default -> base;
        };
        return new Tab(HudText.shortName(tab.label(), 4), colour, tab.unread(), tab.mark() == TabBook.Mark.SELECTED);
    }

    private static int width(List<Tab> tabs) {
        int w = 0;
        for (Tab tab : tabs) w += HudText.width((tab.focused() ? "[" + tab.label() + "]" : tab.label()) + (tab.unread() > 0 ? " " + tab.unread() : "")) + HudText.width("  ");
        return w;
    }

    /** A channel colour from config ("gold", "#55ffff", "&6") as the nearest dock colour. */
    static DockColor colour(String configured) {
        if (configured == null || configured.isBlank()) return DockColor.TEXT;
        String c = configured.trim().toLowerCase(java.util.Locale.ROOT);
        if ((c.startsWith("&") || c.startsWith("§")) && c.length() == 2) {
            int code = Character.digit(c.charAt(1), 16);
            if (code >= 0) return DockColor.values()[DockColor.BLACK.ordinal() + code];
        }
        TextColor named = NamedTextColor.NAMES.value(c.replace(' ', '_'));
        if (named != null) return DockColor.nearest(named.value());
        TextColor hex = TextColor.fromHexString(c.startsWith("#") ? c : "#" + c);
        return hex == null ? DockColor.TEXT : DockColor.nearest(hex.value());
    }

    private String pmLabel(Player player) {
        String text = plugin.lang().plain(player, "hud.pm");
        return text == null || text.isBlank() ? "PM" : text;
    }

    /** The Chat tab of the hub: the newest lines of the player's history and a button to the history screen. */
    private void hubTab(Vystorm.vystorm_core.hub.HubCanvas canvas, Player p) {
        List<ChatHistory.Entry> recent = plugin.history().recent(p.getUniqueId(), Math.max(1, canvas.height() - 1));
        int row = 0;
        for (int i = recent.size() - 1; i >= 0 && row < canvas.height() - 1; i--, row++) {
            ChatHistory.Entry entry = recent.get(i);
            canvas.statLine(0, row, Component.text(entry.name(), entry.mention() ? NamedTextColor.GOLD : NamedTextColor.WHITE),
                    Component.text(entry.text()));
        }
        ChatService service = plugin.service();
        if (service != null && service.settings().active(Settings.Feature.CHAT_HISTORY))
            canvas.button(0, canvas.height() - 1, Component.text(plugin.lang().plain(p, "hud.open-history")), () -> plugin.openPanel(p, "history", ""));
    }
}
