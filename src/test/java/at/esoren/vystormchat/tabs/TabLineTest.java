package at.esoren.vystormchat.tabs;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormchat.tabs.ChatTabs.Tab;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

/** Unit tests for the pure tab line drawing and fitting in {@link TabLine}. Any thread. */
class TabLineTest {
    private static Tab tab(String key, String label, TabBook.Mark mark, int unread, boolean closable) {
        return new Tab(key, label, "#", NamedTextColor.WHITE, mark, unread, closable, Component.text(label));
    }

    @Test
    void givenBlankOrUnknownColour_whenParsed_thenWhite() {
        assertEquals(NamedTextColor.WHITE, TabLine.colour(null));
        assertEquals(NamedTextColor.WHITE, TabLine.colour("  "));
        assertEquals(NamedTextColor.WHITE, TabLine.colour("not-a-colour"));
    }

    @Test
    void givenLegacyCode_whenParsed_thenNamedColour() {
        assertEquals(NamedTextColor.GOLD, TabLine.colour("&6"));
        assertEquals(NamedTextColor.AQUA, TabLine.colour("§b"));
    }

    @Test
    void givenSpaceAndLetters_whenMeasured_thenFontAdvancesAndBoldAddsOnePerVisibleChar() {
        assertEquals(4, TabLine.width(" ", false));
        assertEquals(6 + 6, TabLine.width("ab", false));
        assertEquals(6 + 6 + 2, TabLine.width("ab", true));
        assertEquals(4, TabLine.width(" ", true));
    }

    @Test
    void givenShortLine_whenFitted_thenUnchanged() {
        List<Tab> tabs = List.of(tab("all", "All", TabBook.Mark.SELECTED, 0, false), tab("c.g", "Global", TabBook.Mark.IDLE, 0, false));
        assertEquals(tabs, TabLine.fit(tabs, TabLine.LINE_WIDTH));
    }

    @Test
    void givenManyPrivateTabs_whenFitted_thenSelectedKeepsNameAndLineFits() {
        List<Tab> tabs = new ArrayList<>();
        tabs.add(tab("all", "Everything", TabBook.Mark.SELECTED, 0, false));
        for (int i = 0; i < 20; i++) tabs.add(tab("p.player" + i, "Player" + i, TabBook.Mark.IDLE, 0, true));
        List<Tab> fitted = TabLine.fit(tabs, TabLine.LINE_WIDTH);
        assertEquals("Everything", fitted.get(0).label());
        assertTrue(TabLine.lineWidth(fitted) <= TabLine.LINE_WIDTH);
        assertTrue(fitted.size() < tabs.size());
    }

    @Test
    void givenUnreadTab_whenLineDrawn_thenCountShownAndClickSelectsTab() {
        Component line = TabLine.line(List.of(tab("c.trade", "Trade", TabBook.Mark.UNREAD, 3, false)), Component.text("close"), false);
        String plain = PlainTextComponentSerializer.plainText().serialize(line);
        assertEquals("# Trade 3", plain);
        assertEquals("/vchat tab c.trade", line.children().get(0).clickEvent().value());
    }
}
