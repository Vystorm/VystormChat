package at.esoren.vystormchat.integrations;

import at.esoren.vystormchat.tabs.TabLine;
import at.esoren.vystormchat.tabs.ChatTabs;
import at.esoren.vystormchat.tabs.TabBook;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** Verifies chat look behavior. Runs on any thread with isolated fixtures. */
class ChatLookTest {
    /** A look stub that records chips: "[state|width]" texts instead of Core's glyphs. */
    static final class Stub implements ChatLookLink.Look {
        final List<String> chips = new ArrayList<>();
        boolean shows = true;
        @Override public boolean shows(Player player) { return shows; }
        @Override public Component bar(TextColor colour) { return Component.text("|", colour); }
        @Override public Component chip(Component label, int labelWidth, ChatLookLink.Chip state) {
            chips.add(state + ":" + labelWidth);
            return Component.text().append(Component.text("[")).append(label).append(Component.text("]")).build();
        }
        @Override public Component space(int px) { return Component.text("_".repeat(px)); }
    }

    private static ChatTabs.Tab tab(String key, String label, TabBook.Mark mark, int unread, boolean closable) {
        return new ChatTabs.Tab(key, label, "*", NamedTextColor.AQUA, mark, unread, closable, Component.text("hover " + label));
    }

    private static String plain(Component c) { return PlainTextComponentSerializer.plainText().serialize(c); }

    @Test void givenLook_whenTabLine_thenEveryTabIsAChipWithItsState() {
        Stub stub = new Stub();
        Component line = TabLine.chipLine(List.of(tab("all", "All", TabBook.Mark.SELECTED, 0, false),
                tab("c.global", "Global", TabBook.Mark.MENTION, 2, false), tab("c.trade", "Trade", TabBook.Mark.UNREAD, 1, false),
                tab("c.local", "Local", TabBook.Mark.IDLE, 0, false)), Component.text("close"), true, new ChatLookLink(stub));
        assertNotNull(line);
        assertEquals("[* All]__[* Global 2!]__[* Trade 1]__[* Local]", plain(line));
        assertEquals(List.of("SELECTED:" + TabLine.width("* All", true), "MENTION:" + TabLine.width("* Global 2!", false),
                "UNREAD:" + TabLine.width("* Trade 1", false), "NORMAL:" + TabLine.width("* Local", false)), stub.chips);
    }

    @Test void givenLook_whenTabLine_thenChipClicksSelectAndSelectedLabelIsBoldNotUnderlined() {
        Component line = TabLine.chipLine(List.of(tab("all", "All", TabBook.Mark.SELECTED, 0, false), tab("c.trade", "Trade", TabBook.Mark.IDLE, 0, false)),
                Component.text("close"), true, new ChatLookLink(new Stub()));
        Component all = line.children().get(0);
        assertEquals(ClickEvent.runCommand("/vchat tab all"), all.clickEvent());
        Component label = all.children().get(1).children().get(0);
        assertEquals(TextDecoration.State.TRUE, label.decoration(TextDecoration.BOLD));
        assertNotEquals(TextDecoration.State.TRUE, label.decoration(TextDecoration.UNDERLINED));
        assertEquals(ClickEvent.runCommand("/vchat tab c.trade"), line.children().get(2).clickEvent());
    }

    @Test void givenBlinkOff_thenUnreadChipsStaySteady() {
        Stub stub = new Stub();
        TabLine.chipLine(List.of(tab("c.trade", "Trade", TabBook.Mark.UNREAD, 1, false), tab("c.global", "Global", TabBook.Mark.MENTION, 1, false)),
                Component.text("close"), false, new ChatLookLink(stub));
        assertTrue(stub.chips.stream().allMatch(c -> c.startsWith("NORMAL:")), stub.chips.toString());
    }

    @Test void givenPrivateTab_thenCloseButtonFollowsTheChip() {
        Component line = TabLine.chipLine(List.of(tab("p.bob", "Bob", TabBook.Mark.IDLE, 0, true)), Component.text("close"), true, new ChatLookLink(new Stub()));
        assertEquals("[* Bob] ✕", plain(line));
        assertEquals(ClickEvent.runCommand("/vchat tab x.bob"), line.children().get(1).clickEvent());
    }

    @Test void givenNoLook_thenNoChipsAndNoBar() {
        ChatLookLink off = new ChatLookLink();
        assertNull(TabLine.chipLine(List.of(tab("all", "All", TabBook.Mark.SELECTED, 0, false)), Component.text("c"), true, off));
        Component line = Component.text("hi");
        assertSame(line, off.withBar(Mockito.mock(Player.class), NamedTextColor.AQUA, line));
        assertSame(line, off.withBarAlways(NamedTextColor.AQUA, line));
        assertFalse(off.shows(Mockito.mock(Player.class)));
    }

    @Test void givenLook_whenPlayerHasItOff_thenLineUnchanged() {
        Stub stub = new Stub();
        stub.shows = false;
        ChatLookLink link = new ChatLookLink(stub);
        Component line = Component.text("hi");
        assertSame(line, link.withBar(Mockito.mock(Player.class), NamedTextColor.AQUA, line));
        stub.shows = true;
        Component barred = link.withBar(Mockito.mock(Player.class), TextColor.color(0x55FFFF), line);
        assertEquals("|hi", plain(barred));
        assertEquals(TextColor.color(0x55FFFF), ((TextComponent) barred.children().get(0)).color());
    }

    @Test void givenLookThatFails_thenPlainLineAndNoChip() {
        ChatLookLink.Look broken = new ChatLookLink.Look() {
            @Override public boolean shows(Player player) { throw new IllegalStateException("boom"); }
            @Override public Component bar(TextColor colour) { throw new IllegalStateException("boom"); }
            @Override public Component chip(Component label, int labelWidth, ChatLookLink.Chip state) { throw new NoClassDefFoundError("old core"); }
            @Override public Component space(int px) { return Component.empty(); }
        };
        ChatLookLink link = new ChatLookLink(broken);
        assertFalse(link.shows(Mockito.mock(Player.class)));
        assertNull(TabLine.chipLine(List.of(tab("all", "All", TabBook.Mark.SELECTED, 0, false)), Component.text("c"), true, link));
        Component line = Component.text("x");
        assertSame(line, link.withBarAlways(NamedTextColor.RED, line));
    }

    @Test void givenManyTabs_thenChipLineStillFitsOneChatLine() {
        List<ChatTabs.Tab> tabs = new ArrayList<>();
        tabs.add(tab("all", "All", TabBook.Mark.SELECTED, 0, false));
        for (String name : new String[] { "Global", "Local", "World", "Trade", "Staff", "Party", "Faction" }) tabs.add(tab("c." + name.toLowerCase(), name, TabBook.Mark.IDLE, 0, false));
        for (String name : new String[] { "Alexander", "Bartholomew", "Christopher" }) tabs.add(tab("p." + name.toLowerCase(), name, TabBook.Mark.UNREAD, 3, true));
        Stub stub = new Stub();
        TabLine.chipLine(tabs, Component.text("c"), true, new ChatLookLink(stub));
        List<ChatTabs.Tab> fitted = TabLine.fit(tabs, TabLine.LINE_WIDTH - TabLine.CHIP_EXTRA * tabs.size());
        assertEquals(fitted.size(), stub.chips.size());
        assertTrue(TabLine.lineWidth(fitted) <= TabLine.LINE_WIDTH - TabLine.CHIP_EXTRA * tabs.size());
    }

    @Test void givenTabBook_thenRemembersHowTheLastLineWasDrawn() {
        TabBook book = new TabBook();
        assertNull(book.lineLook(), "no line yet: a pack load must not send an extra line");
        book.lineLook(false);
        assertEquals(Boolean.FALSE, book.lineLook());
        book.lineLook(true);
        assertEquals(Boolean.TRUE, book.lineLook());
    }

    @Test void givenShippedConfig_thenLookOnByDefault() throws Exception {
        YamlConfiguration shipped = new YamlConfiguration();
        try (var in = ChatLookTest.class.getClassLoader().getResourceAsStream("config.yml")) {
            shipped.loadFromString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        assertTrue(shipped.getBoolean("chat-look.enabled", false));
    }
}
