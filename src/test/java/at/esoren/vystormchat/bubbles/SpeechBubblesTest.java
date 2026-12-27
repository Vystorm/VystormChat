package at.esoren.vystormchat.bubbles;

import at.esoren.vystormchat.ChatPlugin;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.region.AreaFlag;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Verifies speech bubbles behavior. Runs on any thread with isolated fixtures. */
class SpeechBubblesTest {
    @Test
    void missingCapabilityAllowsBubblesWithoutAccessingCoreServices() {
        ChatPlugin plugin = mock(ChatPlugin.class);
        Player writer = mock(Player.class);
        try (var core = mockStatic(CoreApi.class)) {
            assertTrue(ChatFlags.register(plugin).allowsSpeechBubbles(writer));
            core.verify(() -> CoreApi.has("area-flags"));
        }
        verifyNoInteractions(plugin, writer);
    }

    @Test
    void deniedAtWriterLocationStopsBeforeReplacingOrSpawningADisplay() {
        ChatPlugin plugin = mock(ChatPlugin.class, RETURNS_DEEP_STUBS);
        Player writer = mock(Player.class);
        Location at = new Location(null, 10, 70, 20);
        when(writer.isOnline()).thenReturn(true);
        when(writer.getLocation()).thenReturn(at);
        when(plugin.getConfig().getBoolean("bubbles.enabled", true)).thenReturn(true);
        String label = "area-flag.speech-bubbles";
        when(plugin.lang().ref(label)).thenReturn("label");
        when(plugin.lang().ref(label + "-desc")).thenReturn("description");
        var flag = plugin.core().area().flags().register(plugin.owner(), "speech-bubbles", AreaFlag.Kind.PLAYER,
                "label", "description");
        when(flag.allowed(writer, at)).thenReturn(false);
        ChatFlags flags = ChatFlags.register(plugin);
        when(plugin.flags()).thenReturn(flags);

        new SpeechBubbles(plugin).show(writer, "hello", Set.of());

        verify(flag).allowed(writer, at);
        verify(writer, never()).getUniqueId();
        verify(writer, never()).getWorld();
    }

    @Test
    void allLanguagesContainTheRegisteredFlagLabelAndDescription() {
        for (String code : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
            var yaml = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            var flags = yaml.getConfigurationSection("area-flag");
            assertNotNull(flags, code);
            assertEquals(Set.of(ChatFlags.SPEECH_BUBBLES, ChatFlags.SPEECH_BUBBLES + "-desc"), flags.getKeys(false), code);
            for (String key : flags.getKeys(false)) assertFalse(flags.getString(key, "").isBlank(), code + " " + key);
        }
    }

    @Test
    void givenShortText_whenWrapped_thenOneLine() {
        assertEquals(List.of("hello there"), SpeechBubbles.wrap("  hello   there ", 24, 3));
    }

    @Test
    void givenLongText_whenWrapped_thenLinesAtSpacesAndCut() {
        List<String> lines = SpeechBubbles.wrap("the quick brown fox jumps over the lazy dog again and again", 12, 3);
        assertEquals(3, lines.size());
        assertTrue(lines.stream().allMatch(l -> l.length() <= 13));
        assertTrue(lines.getLast().endsWith("…"));
        assertEquals("the quick", lines.getFirst());
    }

    @Test
    void givenVeryLongWord_whenWrapped_thenItIsSplit() {
        List<String> lines = SpeechBubbles.wrap("aaaaaaaaaaaaaaaaaaaaaaaaa", 10, 3);
        assertEquals(List.of("aaaaaaaaaa", "aaaaaaaaaa", "aaaaa"), lines);
    }
}
