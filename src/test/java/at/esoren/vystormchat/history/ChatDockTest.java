package at.esoren.vystormchat.history;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.DockColor;
import Vystorm.vystorm_core.screen.DockLine;
import Vystorm.vystorm_core.screen.DockView;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Verifies chat dock behavior. Runs on any thread with isolated fixtures. */
class ChatDockTest {
    static String text(DockLine line) {
        StringBuilder out = new StringBuilder();
        for (DockLine.Piece p : line.left()) if (p instanceof DockLine.Text t) out.append(t.text());
        return out.toString();
    }

    @Test
    void givenTabsAndLines_whenComposed_thenTabsComeFirstInTheirColoursAndTheNewestLineIsAtTheBottom() {
        DockView view = ChatDock.compose(List.of(new ChatDock.Tab("Glob", DockColor.WHITE, 0, true), new ChatDock.Tab("Trad", DockColor.ORANGE, 3, false)),
                List.of(new ChatDock.Line("[Trad] ", DockColor.ORANGE, "Bob", "newest", false), new ChatDock.Line("[Glob] ", DockColor.WHITE, "Alex", "older", false)),
                true);
        assertEquals(3, view.lines().size());
        DockLine tabs = view.lines().get(0);
        assertEquals("[Glob]  Trad 3", text(tabs));
        assertEquals(DockColor.ORANGE, ((DockLine.Text) tabs.left().get(1)).colour());
        assertEquals("+3", ((DockLine.Text) tabs.right().getFirst()).text());
        assertEquals("[Glob] Alex: older", text(view.lines().get(1)));
        assertEquals("[Trad] Bob: newest", text(view.lines().get(2)));
        assertEquals(DockColor.ORANGE, ((DockLine.Text) view.lines().get(2).left().getFirst()).colour(), "channel prefix in its colour");
        assertFalse(view.highlight());
    }

    @Test
    void givenAMentionAsNewest_whenComposed_thenTheTileGlowsAndTheLineIsMarked() {
        DockView view = ChatDock.compose(List.of(), List.of(new ChatDock.Line("[Glob] ", DockColor.WHITE, "Bob", "hi @Alex", true)), false);
        assertTrue(view.highlight());
        assertEquals(1, view.lines().size());
        assertEquals("@ [Glob] Bob: hi @Alex", text(view.lines().getFirst()));
    }

    @Test
    void givenNoLines_whenComposed_thenTheTileIsEmptyAndFreesItsSlots() {
        assertTrue(ChatDock.compose(List.of(new ChatDock.Tab("Glob", DockColor.WHITE, 0, true)), List.of(), true).isEmpty());
    }

    @Test
    void givenManyIdleTabs_whenComposed_thenIdleTabsGoFirstSoUnreadCountsStay() {
        List<ChatDock.Tab> tabs = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) tabs.add(new ChatDock.Tab("Ch" + i, DockColor.WHITE, 0, false));
        tabs.add(new ChatDock.Tab("Last", DockColor.AQUA, 5, false));
        DockView view = ChatDock.compose(tabs, List.of(new ChatDock.Line("[x] ", DockColor.WHITE, "a", "b", false)), true);
        assertTrue(text(view.lines().getFirst()).contains("Last 5"));
    }

    @Test
    void givenConfiguredChannelColours_whenMapped_thenNamesHexAndLegacyCodesWork() {
        assertEquals(DockColor.ORANGE, ChatDock.colour("gold"));
        assertEquals(DockColor.AQUA, ChatDock.colour("#55ffff"));
        assertEquals(DockColor.LIME, ChatDock.colour("&a"));
        assertEquals(DockColor.TEXT, ChatDock.colour(null));
        assertEquals(DockColor.TEXT, ChatDock.colour("not a colour"));
    }
}
