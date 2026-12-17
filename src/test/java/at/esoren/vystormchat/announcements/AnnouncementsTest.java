package at.esoren.vystormchat.announcements;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.testing.TestCore;
import at.esoren.vystormchat.ui.ChatPanelTest;

import Vystorm.vystorm_core._uiMethods.dialog.DialogInterface;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import java.nio.file.Path;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import static org.mockito.Mockito.*;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies announcements behavior. Runs on any thread with isolated fixtures. */
class AnnouncementsTest {
    @Test void deleteShowsSavedTextAndRequiresConfirmation(@TempDir Path directory) throws Exception {
        ChatPlugin plugin = mock(ChatPlugin.class);
        var core = TestCore.api();
        var dialogs = mock(DialogInterface.class);
        when(core.dialogs()).thenReturn(dialogs);
        when(plugin.core()).thenReturn(core);
        when(plugin.lang()).thenReturn(ChatPanelTest.language());
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        Player actor = mock(Player.class);
        when(actor.locale()).thenReturn(java.util.Locale.US);
        when(actor.hasPermission("vystormchat.announce")).thenReturn(true);
        var planner = new Announcements(plugin, directory.resolve("announcements.yml"));
        var saved = new Announcements.Announcement(1, "Meet at spawn", 5, "", true);
        assertTrue(planner.put(saved));
        planner.edit(actor, 1);
        var request = ArgumentCaptor.forClass(DialogRequest.class);
        verify(dialogs).open(any(), eq(actor), request.capture());
        request.getValue().buttons().getLast().action().accept(actor, null);
        var confirm = ArgumentCaptor.forClass(Runnable.class);
        var cancel = ArgumentCaptor.forClass(Runnable.class);
        verify(dialogs).confirm(any(), eq(actor), anyString(), contains("Meet at spawn"), confirm.capture(), cancel.capture(), any());
        cancel.getValue().run();
        assertEquals(java.util.List.of(saved), planner.all());
        confirm.getValue().run();
        assertTrue(planner.all().isEmpty());
        assertTrue(new Announcements(plugin, directory.resolve("announcements.yml")).all().isEmpty());
    }

    @Test void sendNowPreviewsTheDraftAndRefusesAnEditMadeAfterPreview(@TempDir Path directory) throws Exception {
        var plugin = mock(ChatPlugin.class);
        var core = TestCore.api();
        var dialogs = mock(DialogInterface.class);
        when(core.dialogs()).thenReturn(dialogs);
        when(plugin.core()).thenReturn(core);
        when(plugin.lang()).thenReturn(ChatPanelTest.language());
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        var actor = mock(Player.class);
        when(actor.locale()).thenReturn(java.util.Locale.US);
        when(actor.hasPermission("vystormchat.announce")).thenReturn(true);
        var planner = new Announcements(plugin, directory.resolve("announcements.yml"));
        var saved = new Announcements.Announcement(1, "Original", 3, "", true);
        planner.put(saved);
        planner.edit(actor, 1);
        var request = ArgumentCaptor.forClass(DialogRequest.class);
        verify(dialogs).open(any(), eq(actor), request.capture());
        var response = mock(Vystorm.vystorm_core.compat.dialog.DialogResponseView.class);
        when(response.getText("text")).thenReturn("Draft to broadcast");
        when(response.getText("minutes")).thenReturn("12");
        request.getValue().buttons().get(2).action().accept(actor, response);
        var confirm = ArgumentCaptor.forClass(Runnable.class);
        verify(dialogs).confirm(any(), eq(actor), anyString(), contains("Draft to broadcast"), confirm.capture(), any(), any());
        var newer = new Announcements.Announcement(1, "Saved by another moderator", 8, "", true);
        planner.put(newer);
        confirm.getValue().run();
        assertEquals(java.util.List.of(newer), planner.all());
    }

    @Test void importingLegacySchedulePersistsTheFirstDeadline(@TempDir Path directory) throws Exception {
        var file = directory.resolve("announcements.yml");
        java.nio.file.Files.writeString(file, "announcements:\n  1:\n    text: Daily\n    minutes: 1440\n");
        ChatPlugin plugin = mock(ChatPlugin.class);
        var core = TestCore.api();
        when(plugin.core()).thenReturn(core);
        new Announcements(plugin, file);
        var first = YamlConfiguration.loadConfiguration(file.toFile()).getLong("announcements.1.last-broadcast");
        assertTrue(first > 0);
        new Announcements(plugin, file);
        assertEquals(first, YamlConfiguration.loadConfiguration(file.toFile()).getLong("announcements.1.last-broadcast"));
    }

    @Test
    void givenIntervals_whenChecked_thenDueOnlyAfterTheirMinutes() {
        var every10 = new Announcements.Announcement(1, "Vote for us!", 10, "", true);
        assertTrue(Announcements.due(every10, null, 0), "never sent");
        assertFalse(Announcements.due(every10, 0L, 599_999));
        assertTrue(Announcements.due(every10, 0L, 600_000));
        assertFalse(Announcements.due(new Announcements.Announcement(2, "x", 10, "", false), null, 0), "paused");
    }

    @Test
    void givenOutOfRangeValues_whenCreated_thenClamped() {
        assertEquals(1, new Announcements.Announcement(1, "x", 0, null, true).minutes());
        assertEquals(10_080, new Announcements.Announcement(1, "x", 99_999, null, true).minutes());
        assertEquals("", new Announcements.Announcement(1, "x", 5, null, true).world());
    }
}
