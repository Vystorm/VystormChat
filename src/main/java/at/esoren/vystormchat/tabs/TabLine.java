package at.esoren.vystormchat.tabs;

import static at.esoren.vystormchat.tabs.ChatTabs.BLINK_MENTION;
import static at.esoren.vystormchat.tabs.ChatTabs.BLINK_UNREAD;
import static at.esoren.vystormchat.tabs.ChatTabs.COMMAND;

import at.esoren.vystormchat.integrations.ChatLookLink;
import at.esoren.vystormchat.tabs.ChatTabs.Tab;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * Draws the chat tab line (plain or as chips of the chat look) and fits it into one chat line by pixel width; also reads
 * configured tab colours. Pure functions of their arguments, no server access. Any thread. Internal, not API.
 */
public final class TabLine {
    private TabLine() {}

    /** Internal, not API. */
    public static TextColor colour(String configured) {
        if (configured == null || configured.isBlank()) return NamedTextColor.WHITE;
        String c = configured.trim().toLowerCase(Locale.ROOT);
        if ((c.startsWith("&") || c.startsWith("§")) && c.length() == 2) {
            int code = Character.digit(c.charAt(1), 16);
            if (code >= 0) return legacy(code);
        }
        TextColor named = NamedTextColor.NAMES.value(c.replace(' ', '_'));
        if (named != null) return named;
        TextColor hex = TextColor.fromHexString(c.startsWith("#") ? c : "#" + c);
        return hex == null ? NamedTextColor.WHITE : hex;
    }

    private static NamedTextColor legacy(int code) {
        NamedTextColor[] order = { NamedTextColor.BLACK, NamedTextColor.DARK_BLUE, NamedTextColor.DARK_GREEN, NamedTextColor.DARK_AQUA,
                NamedTextColor.DARK_RED, NamedTextColor.DARK_PURPLE, NamedTextColor.GOLD, NamedTextColor.GRAY, NamedTextColor.DARK_GRAY,
                NamedTextColor.BLUE, NamedTextColor.GREEN, NamedTextColor.AQUA, NamedTextColor.RED, NamedTextColor.LIGHT_PURPLE,
                NamedTextColor.YELLOW, NamedTextColor.WHITE };
        return order[code];
    }

    /**
     * The clickable tab line. Selected: bold and underlined in its colour, fitted to one chat line by {@link #fit}; unread: count in the blink
     * marker colour; mention or private: "!" and the stronger marker. Pure apart from the given texts.
     */
    static Component line(List<Tab> tabs, Component closeHover, boolean blink) {
        tabs = fit(tabs, LINE_WIDTH);
        TextComponent.Builder out = Component.text();
        boolean first = true;
        for (Tab tab : tabs) {
            if (!first) out.append(Component.text(" ")); // one space: the icons already separate the tabs
            first = false;
            TextColor marker = switch (tab.mark()) {
                case MENTION -> blink ? BLINK_MENTION : NamedTextColor.RED;
                case UNREAD -> blink ? BLINK_UNREAD : NamedTextColor.GOLD;
                default -> null;
            };
            TextComponent.Builder piece = Component.text();
            if (tab.mark() == TabBook.Mark.SELECTED) {
                piece.append(Component.text(tab.icon() + " " + tab.label(), tab.colour()).decorate(TextDecoration.BOLD, TextDecoration.UNDERLINED));
            } else {
                piece.append(Component.text(tab.icon() + " ", marker != null ? marker : tab.colour()));
                piece.append(Component.text(tab.label(), marker != null ? marker : tab.colour()));
            }
            if (tab.unread() > 0 && tab.mark() != TabBook.Mark.SELECTED)
                piece.append(Component.text(" " + Math.min(99, tab.unread()) + (tab.mark() == TabBook.Mark.MENTION ? "!" : ""), marker != null ? marker : NamedTextColor.GOLD));
            piece.clickEvent(ClickEvent.runCommand(COMMAND + tab.key())).hoverEvent(HoverEvent.showText(tab.hover()));
            out.append(piece.build());
            if (tab.closable())
                out.append(Component.text(" ✕", NamedTextColor.DARK_GRAY)
                        .clickEvent(ClickEvent.runCommand(COMMAND + TabBook.CLOSE_PREFIX + tab.key().substring(TabBook.PM_PREFIX.length())))
                        .hoverEvent(HoverEvent.showText(closeHover)));
        }
        return out.build();
    }

    /** Default chat width in GUI pixels (320 at 100 % scale); the tab line must stay within it. Internal, not API. */
    public static final int LINE_WIDTH = 320;

    /** Advance of a char in Minecraft's default font (glyph width + 1); other chars (icons, symbols) count a cautious 9. */
    static int advance(char c) {
        if (c == ' ') return 4;
        if (c == '\'') return 3;
        if ("!,.:;|i".indexOf(c) >= 0) return 2;
        if ("l`".indexOf(c) >= 0) return 3;
        if ("It[]".indexOf(c) >= 0) return 4;
        if ("fk<>(){}*\"".indexOf(c) >= 0) return 5;
        if (c == '@' || c == '~') return 7;
        if (c < 128) return 6;
        return 9;
    }

    /** Pixel width of a text; bold adds one pixel per visible char. Internal, not API. */
    public static int width(String text, boolean bold) {
        int w = 0;
        for (int i = 0; i < text.length(); i++) w += advance(text.charAt(i)) + (bold && text.charAt(i) != ' ' ? 1 : 0);
        return w;
    }

    private static String shown(Tab tab) {
        String s = tab.label().isEmpty() ? tab.icon() : tab.icon() + " " + tab.label();
        if (tab.mark() != TabBook.Mark.SELECTED && tab.unread() > 0)
            s += " " + Math.min(99, tab.unread()) + (tab.mark() == TabBook.Mark.MENTION ? "!" : "");
        return s;
    }

    /** Pixel width of the rendered line (tabs, one space between them, " ✕" behind closable ones). Internal, not API. */
    public static int lineWidth(List<Tab> tabs) {
        int w = 0;
        for (Tab t : tabs) {
            if (w > 0) w += advance(' ');
            w += width(shown(t), t.mark() == TabBook.Mark.SELECTED);
            if (t.closable()) w += width(" ✕", false);
        }
        return w;
    }

    private static Tab relabel(Tab t, int level) {
        if (t.mark() == TabBook.Mark.SELECTED || level == 0) return t;
        String label = t.label();
        if (level == 1) {
            if (label.codePointCount(0, label.length()) > 4) label = label.substring(0, label.offsetByCodePoints(0, 4));
        } else {
            label = t.icon().isEmpty() && !label.isEmpty() ? label.substring(0, label.offsetByCodePoints(0, 1)) : "";
        }
        return new Tab(t.key(), label, t.icon(), t.colour(), t.mark(), t.unread(), t.closable(), t.hover());
    }

    /**
     * Makes the tab line fit one chat line of {@code max} pixels: the selected tab always keeps its full name, the others
     * shrink step by step (full name, four letters, icon only); if that is still too wide, private tabs fold from the
     * end into one "icon +N" tab (a selected private tab stays; the folded tab opens the first hidden conversation).
     * Internal, not API.
     */
    public static List<Tab> fit(List<Tab> tabs, int max) {
        List<Tab> cur = tabs;
        for (int level = 0; level <= 2; level++) {
            cur = new ArrayList<>();
            for (Tab t : tabs) cur.add(relabel(t, level));
            if (lineWidth(cur) <= max) return cur;
        }
        List<Integer> foldable = new ArrayList<>();
        for (int i = 0; i < cur.size(); i++) if (cur.get(i).closable() && cur.get(i).mark() != TabBook.Mark.SELECTED) foldable.add(i);
        for (int h = 1; h <= foldable.size(); h++) {
            List<Integer> hide = foldable.subList(foldable.size() - h, foldable.size());
            List<Tab> hidden = new ArrayList<>();
            for (int i : hide) hidden.add(cur.get(i));
            List<Tab> out = new ArrayList<>();
            for (int i = 0; i < cur.size(); i++) {
                if (i == hide.get(0)) out.add(more(hidden));
                if (!hide.contains(i)) out.add(cur.get(i));
            }
            if (lineWidth(out) <= max || h == foldable.size()) return out;
        }
        return cur;
    }

    private static Tab more(List<Tab> hidden) {
        TabBook.Mark mark = TabBook.Mark.IDLE;
        int unread = 0;
        Component hover = Component.empty();
        for (Tab t : hidden) {
            if (t.mark() == TabBook.Mark.MENTION || (t.mark() == TabBook.Mark.UNREAD && mark != TabBook.Mark.MENTION)) mark = t.mark();
            unread += t.unread();
            if (t != hidden.get(0)) hover = hover.appendNewline();
            hover = hover.append(t.hover());
        }
        Tab f = hidden.get(0);
        return new Tab(f.key(), "+" + hidden.size(), f.icon(), f.colour(), mark, unread, false, hover);
    }

    /** Extra width of a tab drawn as a chip: padding on both sides minus the narrower gap (2 px instead of a 4 px space). Internal, not API. */
    public static final int CHIP_EXTRA = 2 * 3 + 2 - 4;

    /**
     * The tab line in the Vystorm chat look (1.26.0): every tab is a chip (the chat look font of Core), the selected one
     * gold tinted with its label bold, unread and mention chips pulse with Core's pack (steady when blinking is off).
     * Null when the look cannot draw a chip (the caller sends the plain line).
     * Internal, not API.
     */
    public static Component chipLine(List<Tab> tabs, Component closeHover, boolean blink, ChatLookLink look) {
        tabs = fit(tabs, LINE_WIDTH - CHIP_EXTRA * tabs.size());
        TextComponent.Builder out = Component.text();
        boolean first = true;
        for (Tab tab : tabs) {
            if (!first) {
                Component gap = look.space(2);
                if (gap == null) return null;
                out.append(gap);
            }
            first = false;
            boolean selected = tab.mark() == TabBook.Mark.SELECTED;
            TextColor marker = switch (tab.mark()) {
                case MENTION -> blink ? BLINK_MENTION : NamedTextColor.RED;
                case UNREAD -> blink ? BLINK_UNREAD : NamedTextColor.GOLD;
                default -> null;
            };
            TextComponent.Builder label = Component.text();
            String text = tab.label().isEmpty() ? tab.icon() : tab.icon() + " " + tab.label();
            // selected: white bold on the gold chip, like the selected tab of Core's hub
            if (selected) label.append(Component.text(text, NamedTextColor.WHITE).decorate(TextDecoration.BOLD));
            else label.append(Component.text(text, marker != null ? marker : tab.colour()));
            if (tab.unread() > 0 && !selected)
                label.append(Component.text(" " + Math.min(99, tab.unread()) + (tab.mark() == TabBook.Mark.MENTION ? "!" : ""), marker != null ? marker : NamedTextColor.GOLD));
            ChatLookLink.Chip state = selected ? ChatLookLink.Chip.SELECTED
                    : !blink || marker == null ? ChatLookLink.Chip.NORMAL
                    : tab.mark() == TabBook.Mark.MENTION ? ChatLookLink.Chip.MENTION : ChatLookLink.Chip.UNREAD;
            Component chip = look.chip(label.build(), width(shown(tab), selected), state);
            if (chip == null) return null;
            out.append(chip.clickEvent(ClickEvent.runCommand(COMMAND + tab.key())).hoverEvent(HoverEvent.showText(tab.hover())));
            if (tab.closable())
                out.append(Component.text(" ✕", NamedTextColor.DARK_GRAY)
                        .clickEvent(ClickEvent.runCommand(COMMAND + TabBook.CLOSE_PREFIX + tab.key().substring(TabBook.PM_PREFIX.length())))
                        .hoverEvent(HoverEvent.showText(closeHover)));
        }
        return out.build();
    }

}
