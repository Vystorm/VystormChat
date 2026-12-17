package at.esoren.vystormchat.chat;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.event.EventPriority;
import org.junit.jupiter.api.Test;

/** Verifies chat conflicts behavior. Runs on any thread with isolated fixtures. */
class ChatConflictsTest {
    @Test void givenEssentialsChatInstalled_whenChecked_thenNamedAsFormatter() {
        assertEquals(List.of("EssentialsChat"), ChatConflicts.formatters(List.of("vystorm_core", "VystormChat", "EssentialsChat", "WorldEdit")));
        assertEquals(List.of(), ChatConflicts.formatters(List.of("vystorm_core", "VystormChat", "DiscordSRV")));
    }

    @Test void givenListeners_whenLate_thenOnlyOtherPluginsAtHighOrHighest() {
        List<ChatConflicts.Listener> listeners = List.of(
                new ChatConflicts.Listener("VystormChat", EventPriority.HIGH),
                new ChatConflicts.Listener("vystorm_core", EventPriority.HIGHEST),
                new ChatConflicts.Listener("DiscordSRV", EventPriority.HIGHEST),
                new ChatConflicts.Listener("Gangs", EventPriority.HIGHEST),
                new ChatConflicts.Listener("PartyChat", EventPriority.LOWEST),
                new ChatConflicts.Listener("Logger", EventPriority.MONITOR),
                new ChatConflicts.Listener("Formatter", EventPriority.HIGH));
        assertEquals(List.of("Formatter", "Gangs"), ChatConflicts.lateListeners(listeners));
    }

    @Test void givenNothing_whenReported_thenSilent() {
        assertEquals(List.of(), ChatConflicts.report(List.of(), List.of()));
    }

    @Test void givenFormatterAlsoLate_whenReported_thenNamedOnce() {
        List<String> lines = ChatConflicts.report(List.of("EssentialsChat"), List.of("EssentialsChat", "Gangs"));
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("EssentialsChat"));
        assertTrue(lines.get(1).contains("Gangs"));
        assertFalse(lines.get(1).contains("EssentialsChat"));
    }

    @Test void givenRendererReplacedTwice_whenWarned_thenOnce() {
        Logger log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        List<String> seen = new ArrayList<>();
        log.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { seen.add(record.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        ChatConflicts conflicts = new ChatConflicts(log);
        conflicts.rendererReplaced("ChatEx");
        conflicts.rendererReplaced("chatex");
        conflicts.rendererReplaced(null);
        assertEquals(2, seen.size());
        assertTrue(seen.get(0).startsWith("ChatEx replaced"));
        assertTrue(seen.get(1).startsWith("another plugin replaced"));

        ChatConflicts named = new ChatConflicts(log);
        named.atStart(List.of("VystormChat"), List.of(new ChatConflicts.Listener("Gangs", EventPriority.HIGHEST)));
        seen.clear();
        named.rendererReplaced(null);
        assertTrue(seen.get(seen.size() - 1).startsWith("another plugin (probably Gangs) replaced"), seen.toString());
    }

    @Test void givenNotAPluginClass_whenOwnerAsked_thenNull() {
        assertNull(ChatConflicts.pluginOf(String.class));
    }
}
