package at.esoren.vystormchat.history;

import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.profile.Profile;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.HudCard;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** Verifies chat hud behavior. Runs on any thread with isolated fixtures. */
class ChatHudTest {
    private final UUID viewer = UUID.randomUUID();
    private final Function<String, String> labels = id -> id.equals(ChatHistory.PM) ? "PM" : id.equals("global") ? "Glob" : id.equals("trade") ? "Trad" : id;

    private static ChatHistory.Entry line(long time, String channel, String name, String text, boolean mention, boolean own) {
        return new ChatHistory.Entry(time, channel, name, text, mention, own);
    }

    // ---- buffer and unread counts

    @Test void newestComesFirstAndTheBufferKeepsOnlyTheConfiguredSize() {
        ChatHistory history = new ChatHistory();
        history.size(20);
        for (int i = 0; i < 30; i++) history.add(viewer, line(1000 + i, "global", "Ann", "m" + i, false, false), "global");
        assertEquals(20, history.channel(viewer, "global", 100).size());
        assertEquals("m29", history.recent(viewer, 2).get(0).text());
        assertEquals("m28", history.recent(viewer, 2).get(1).text());
        assertEquals("m10", history.channel(viewer, "global", 100).getLast().text(), "the ten oldest were dropped");
        history.size(5);
        assertEquals(ChatHistory.MIN_SIZE, history.size(), "the size is clamped");
    }

    @Test void unreadCountsSkipOwnLinesAndTheChannelInFocusAndClearWhenRead() {
        ChatHistory history = new ChatHistory();
        history.add(viewer, line(1, "trade", "Ann", "selling", false, false), "global");
        history.add(viewer, line(2, "trade", "Bob", "buying", false, false), "global");
        history.add(viewer, line(3, "global", "Cy", "hi", false, false), "global");
        history.add(viewer, line(4, "trade", "Me", "mine", false, true), "global");
        assertEquals(2, history.unread(viewer, "trade"));
        assertEquals(0, history.unread(viewer, "global"), "the focus channel is read live");
        assertEquals(2, history.unreadTotal(viewer));
        history.markRead(viewer, "trade");
        assertEquals(0, history.unread(viewer, "trade"));
        assertEquals(0, history.unreadTotal(viewer));
        assertEquals(3, history.channel(viewer, "trade", 10).size(), "reading keeps the history");
    }

    @Test void privateMessagesLiveInTheirOwnTabAndViewersAreIndependent() {
        ChatHistory history = new ChatHistory();
        UUID other = UUID.randomUUID();
        history.add(viewer, line(1, ChatHistory.PM, "Ann", "psst", false, false), "global");
        history.add(other, line(2, "global", "Bob", "hello", false, false), "global");
        assertEquals(1, history.unread(viewer, ChatHistory.PM));
        assertEquals(1, history.channel(viewer, ChatHistory.PM, 10).size());
        assertTrue(history.channel(viewer, "global", 10).isEmpty());
        assertEquals(0, history.unread(other, ChatHistory.PM));
        history.forget(viewer);
        assertTrue(history.recent(viewer, 5).isEmpty());
        assertEquals(1, history.recent(other, 5).size());
    }

    @Test void changedIsReportedOncePerNewLineOrRead() {
        ChatHistory history = new ChatHistory();
        assertFalse(history.takeChanged(viewer));
        history.add(viewer, line(5, "trade", "Ann", "x", false, false), "global");
        assertTrue(history.takeChanged(viewer));
        assertFalse(history.takeChanged(viewer));
        history.markRead(viewer, "trade");
        assertTrue(history.takeChanged(viewer), "the HUD redraws without the count");
        history.markRead(viewer, "trade");
        assertFalse(history.takeChanged(viewer), "nothing to redraw");
        assertEquals(5, history.lastAt(viewer));
    }

    // ---- fade timing

    @Test void theHudFadesAfterTheConfiguredSecondsAndNeverBefore() {
        assertEquals(0, ChatHistory.remainingTicks(0, 10_000, 8), "no message yet");
        assertEquals(160, ChatHistory.remainingTicks(10_000, 10_000, 8), "a fresh line stays 8 seconds (160 ticks)");
        assertEquals(80, ChatHistory.remainingTicks(10_000, 14_000, 8));
        assertEquals(1, ChatHistory.remainingTicks(10_000, 17_990, 8), "the last started tick still shows");
        assertEquals(0, ChatHistory.remainingTicks(10_000, 18_000, 8), "gone exactly at the fade time");
        assertEquals(0, ChatHistory.remainingTicks(10_000, 99_000, 8));
        assertEquals(1200, ChatHistory.remainingTicks(0 + 1, 1, 60));
    }

    // ---- text fitting

    @Test void textIsCutToTheRowWidthWithoutBreakingCharacters() {
        assertEquals("short", HudText.fit("short", HudText.ROW));
        String cut = HudText.fit("x".repeat(100), HudText.ROW);
        assertTrue(cut.endsWith("..") && HudText.width(cut) <= HudText.ROW, cut);
        String emoji = HudText.fit("\uD83D\uDE00".repeat(60), 60);
        assertTrue(emoji.endsWith("..") && !emoji.contains("\uD83D\uD83D"), "surrogate pairs stay whole");
        assertEquals("Glo", HudText.shortName("Global", 3));
        assertEquals("聊天", HudText.shortName("聊天频道", 2));
        assertEquals("", HudText.shortName(null, 4));
    }

    // ---- window layout

    @Test void givenTooManyTabs_whenComposed_thenIdleTabsGoBeforeUnreadOnes() {
        var tabs = List.of(new ChatHud.Tab("Glob", 0, true), new ChatHud.Tab("Loca", 0, false), new ChatHud.Tab("Worl", 0, false),
                new ChatHud.Tab("Wide channel one", 0, false), new ChatHud.Tab("Wide channel two", 0, false), new ChatHud.Tab("Trad", 2, false), new ChatHud.Tab("PM", 1, false));
        ChatHud.View view = ChatHud.compose(tabs, List.of(), 2, labels);
        assertTrue(view.title().endsWith("Trad 2  PM 1") && view.title().startsWith("[Glob]") && !view.title().contains("Wide"), "unread tabs stay, idle ones make room: " + view.title());
        assertEquals("+3", view.value());
    }

    @Test void theWindowShowsTabsWithUnreadCountsAndTheNewestLineLast() {
        var tabs = List.of(new ChatHud.Tab("Glob", 0, true), new ChatHud.Tab("Trad", 3, false));
        var entries = List.of(line(2, "trade", "Bob", "buying iron", false, false), line(1, "global", "Ann", "hello", false, false));
        ChatHud.View view = ChatHud.compose(tabs, entries, 2, labels);
        assertEquals("[Glob]  Trad 3", view.title());
        assertEquals("+3", view.value());
        assertEquals("[Glob] Ann: hello", view.older());
        assertEquals("[Trad] Bob: buying iron", view.newest());
        assertFalse(view.highlight());
        HudCard card = ChatHud.card(view);
        assertEquals(view.older(), card.barText(), "the older line is the second row");
        assertEquals(view.newest(), card.footer(), "the newest line is the third row");
        assertTrue(card.progress() < 0, "no bar");
    }

    @Test void oneLineModeAndMentionsAndPrivateLines() {
        var tabs = List.of(new ChatHud.Tab("Glob", 0, true));
        var mention = line(2, "global", "Ann", "hey Me!", true, false);
        ChatHud.View one = ChatHud.compose(tabs, List.of(mention, line(1, "global", "Bob", "x", false, false)), 1, labels);
        assertEquals("", one.older());
        assertEquals("@ [Glob] Ann: hey Me!", one.newest());
        assertTrue(one.highlight(), "a mention makes the window glow");
        assertEquals("", one.value());
        HudCard card = ChatHud.card(one);
        assertEquals(one.newest(), card.barText());
        assertNull(card.footer(), "one line uses only two rows");
        assertTrue(card.highlight());
        assertEquals("PM Ann: psst", ChatHud.line(line(3, ChatHistory.PM, "Ann", "psst", false, false), labels));
        assertEquals("PM > Ann: ok", ChatHud.line(line(4, ChatHistory.PM, "Ann", "ok", false, true), labels));
        ChatHud.View empty = ChatHud.compose(List.of(), List.of(), 2, labels);
        assertEquals("", empty.newest());
    }

    @Test void everyRowStaysInsideTheWindow() {
        var tabs = new java.util.ArrayList<ChatHud.Tab>();
        for (int i = 0; i < 12; i++) tabs.add(new ChatHud.Tab("Chan" + i, i, i == 0));
        var entries = List.of(line(2, "global", "A".repeat(16), "w".repeat(200), false, false), line(1, "global", "Bo", "long ".repeat(50), false, false));
        ChatHud.View view = ChatHud.compose(tabs, entries, 2, labels);
        int valueWidth = view.value().isEmpty() ? 0 : HudText.width(view.value()) + 8;
        assertTrue(HudText.width(view.title()) <= HudText.ROW - valueWidth, view.title());
        assertTrue(HudText.width(view.older()) <= HudText.ROW && HudText.width(view.newest()) <= HudText.ROW);
    }

    // ---- switches, profile and language

    @Test void bothSwitchesShipOnAndOldConfigsKeepTheirExplicitValues() throws Exception {
        Logger log = Logger.getLogger("ChatHudTest");
        Settings old = new Settings(new YamlConfiguration(), log);
        assertTrue(old.enabled(Settings.Feature.CHAT_HUD), "a missing key counts as on");
        assertTrue(old.enabled(Settings.Feature.CHAT_HISTORY));
        YamlConfiguration explicitOff = new YamlConfiguration();
        explicitOff.set("chat-hud.enabled", false);
        explicitOff.set("chat-history.enabled", false);
        Settings kept = new Settings(explicitOff, log);
        assertFalse(kept.enabled(Settings.Feature.CHAT_HUD), "an explicit false is kept");
        assertFalse(kept.enabled(Settings.Feature.CHAT_HISTORY));
        try (var in = getClass().getResourceAsStream("/config.yml")) {
            YamlConfiguration shipped = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
            assertTrue(shipped.getBoolean("chat-hud.enabled", false));
            assertTrue(shipped.getBoolean("chat-history.enabled", false));
            assertEquals(2, shipped.getInt("chat-hud.lines"));
            assertEquals(8, shipped.getInt("chat-hud.fade-seconds"));
            YamlConfiguration on = new YamlConfiguration();
            on.set("chat-hud.enabled", true);
            on.set("chat-history.enabled", false);
            Settings enabled = new Settings(on, log);
            assertTrue(enabled.active(Settings.Feature.CHAT_HUD));
            assertFalse(enabled.active(Settings.Feature.CHAT_HISTORY), "each part has its own switch");
            on.set("chat.enabled", false);
            assertFalse(new Settings(on, log).active(Settings.Feature.CHAT_HUD), "everything is off while chat is off");
        }
    }

    @Test void theHudToggleIsPerPlayerOnByDefaultAndSurvivesSaving() throws Exception {
        Profile profile = new Profile(viewer);
        assertTrue(profile.hud());
        profile.hud(false);
        assertTrue(profile.takeDirty());
        Profile loaded = Profile.fromYaml(viewer, profile.toYaml());
        assertFalse(loaded.hud());
        assertTrue(Profile.fromYaml(viewer, "version: 1\n").hud(), "profiles saved before 1.24.0 keep the HUD on");
    }

    @Test void everyLanguageHasTheNewTexts() {
        for (String language : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + language + ".yml"));
            for (String key : List.of("hud.pm", "history.title", "history.subtitle", "history.channel", "history.from", "history.time", "history.message",
                    "history.write", "history.private", "history.open", "history.unavailable", "settings.chat-hud", "settings.chat-hud-desc",
                    "switches.chat-hud", "switches.chat-history", "switch-names.chat-hud", "switch-names.chat-history", "commands.vchat.sub.ui.description"))
                assertNotNull(lang.getString(key), language + " " + key);
            if (language.equals("zh_cn")) assertTrue(lang.getString("history.title").codePoints().anyMatch(cp -> cp >= 0x4E00), "real Chinese");
        }
    }
}
