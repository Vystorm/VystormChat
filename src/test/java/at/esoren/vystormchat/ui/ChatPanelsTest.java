package at.esoren.vystormchat.ui;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.announcements.Announcements;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.history.ChatHistory;
import at.esoren.vystormchat.integrations.Hooks;
import at.esoren.vystormchat.messaging.PrivateMessages;
import at.esoren.vystormchat.moderation.Reports;
import at.esoren.vystormchat.moderation.storage.MuteStore;
import at.esoren.vystormchat.moderation.storage.ReportStore;
import at.esoren.vystormchat.profile.Profile;
import at.esoren.vystormchat.profile.States;
import at.esoren.vystormchat.profile.storage.ProfileStore;
import at.esoren.vystormchat.showcase.Showcase;
import at.esoren.vystormchat.testing.TestCore;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Panels;
import com.google.gson.JsonObject;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Verifies chat panels behavior. Runs on any thread with isolated fixtures. */
class ChatPanelsTest {
    private final ChatPlugin plugin = mock(ChatPlugin.class);
    private final Panels core = mock(Panels.class);
    private final Player player = mock(Player.class);
    private final ChatService service = mock(ChatService.class);
    private final ProfileStore profiles = mock(ProfileStore.class);
    private final MuteStore mutes = mock(MuteStore.class);
    private final Reports reports = mock(Reports.class);
    private final ReportStore store = mock(ReportStore.class);
    private final Showcase showcase = mock(Showcase.class);
    private final ChatMenu menu = mock(ChatMenu.class);
    private final Map<String, Boolean> permissions = new HashMap<>();
    private final UUID playerId = UUID.randomUUID();
    private final Profile profile = new Profile(playerId);
    private ChatPanels panels;
    private Lang lang;
    private Settings settings;

    @BeforeEach void setup() throws Exception {
        lang = ChatPanelTest.language();
        when(plugin.lang()).thenReturn(lang);
        var hub = TestCore.api();
        when(plugin.core()).thenReturn(hub);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("ChatPanelsTest"));
        when(plugin.menu()).thenReturn(menu);
        when(plugin.service()).thenReturn(service);
        when(plugin.profiles()).thenReturn(profiles);
        when(plugin.mutes()).thenReturn(mutes);
        when(mutes.timeline(any())).thenAnswer(call -> call.<ReportStore.Report>getArgument(0).history());
        when(plugin.states()).thenReturn(mock(States.class));
        when(plugin.hooks()).thenReturn(mock(Hooks.class));
        when(plugin.messages()).thenReturn(mock(PrivateMessages.class));
        when(plugin.reports()).thenReturn(reports);
        when(reports.store()).thenReturn(store);
        when(store.list(anyLong())).thenReturn(List.of());
        when(plugin.showcase()).thenReturn(showcase);
        when(profiles.get(playerId)).thenReturn(profile);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.isOnline()).thenReturn(true);
        when(player.locale()).thenReturn(Locale.US);
        when(player.hasPermission(anyString())).thenAnswer(call -> permissions.getOrDefault(call.getArgument(0), true));
        try (var in = getClass().getResourceAsStream("/config.yml")) {
            settings = new Settings(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)), Logger.getLogger("ChatPanelsTest"));
        }
        when(service.settings()).thenReturn(settings);
        when(plugin.shortcut(any())).thenAnswer(call -> "/channel " + call.<Channel>getArgument(0).id());
        when(plugin.focus(player)).thenReturn(settings.defaultChannel());
        panels = new ChatPanels(plugin, core);
    }

    private JsonObject render(String name, String arg) {
        return PanelTesting.render(new ChatPanel(Vystorm.vystorm_core.compat.PlatformCompatInterface.DEFAULT).render(ChatPanelTest.context(player, lang, "en"), panels.data(player, name, arg), panels.actions(name)));
    }
    private ReportStore.Report report(UUID id, boolean closed) {
        return new ReportStore.Report(id, UUID.randomUUID(), "Reporter", UUID.randomUUID(), "Target", "Unverified description", System.currentTimeMillis(), closed, List.of());
    }
    private void deny(String permission) { permissions.put("vystormchat." + permission, false); }

    @Test void givenChatOverview_whenRendered_thenChannelsControlsAndPermittedNavigationExist() {
        JsonObject doc = render("chat", "");
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("chat-tabs", "entries", "listen", "message", "spy", "settings", "submit", "ignored", "moderation", "send-once", "announcements")), doc.toString());
        assertFalse(doc.toString().contains("Your party"), "group channels require membership");
        deny("msg"); deny("spy"); deny("ignore"); deny("moderate");
        var ids = PanelTesting.ids(render("chat", ""));
        assertFalse(ids.contains("message") || ids.contains("spy") || ids.contains("ignored") || ids.contains("moderation"));
    }

    @Test void chatButtonsUseTheDisplayedTargetAndExistingActions() {
        var actions = panels.actions("chat");
        var messages = plugin.messages();
        when(messages.partner(playerId)).thenReturn(PrivateMessages.CONSOLE);
        var reply = panels.data(player, "chat", "").controls().stream().filter(c -> c.id().equals("reply")).findFirst().orElseThrow();
        when(messages.partner(playerId)).thenReturn(UUID.randomUUID());
        assertTrue(actions.run(player, "reply", reply.target(), null).success());
        verify(menu).replyDialog(player, PrivateMessages.CONSOLE);
        assertTrue(actions.run(player, "replylock", reply.target(), true).success());
        verify(menu).lockReply(player, PrivateMessages.CONSOLE, true);
        assertTrue(actions.run(player, "send-once", "local", null).success());
        verify(menu).sendOnce(player, settings.channel("local"));
        verify(plugin, never()).focus(eq(player), any());
        var planner = mock(Announcements.class);
        when(plugin.announcements()).thenReturn(planner);
        assertTrue(actions.run(player, "announcements", "", null).success());
        verify(planner).open(player);
        deny("announce");
        assertFalse(actions.run(player, "announcements", "", null).success());
        assertTrue(actions.run(player, "hub", "", null).success());
        verify(player).performCommand("vmenu");
        assertTrue(panels.actions("moderation").run(player, "mutes", "", null).success());
        verify(menu).mutes(player, true);
    }

    @Test void sendOnceSubmitsThroughTheChannelServiceWithoutChangingFocus() {
        var dialogs = mock(Vystorm.vystorm_core._uiMethods.dialog.DialogInterface.class);
        when(plugin.core().dialogs()).thenReturn(dialogs);
        var channel = settings.channel("local");
        var menu = new ChatMenu(plugin);
        menu.sendOnce(player, channel);
        org.mockito.ArgumentCaptor<java.util.function.Consumer<String>> submit = org.mockito.ArgumentCaptor.captor();
        verify(dialogs).prompt(any(), eq(player), contains(channel.displayName()), anyString(), eq(""), submit.capture(), any(), any());
        when(plugin.openPanel(player, "chat", "")).thenReturn(true);
        submit.getValue().accept("Hello nearby");
        verify(plugin).sendTo(player, channel, "Hello nearby", ChatService.Source.COMMAND);
        verify(plugin, never()).focus(eq(player), any());
    }

    @Test void clearConfirmationDefersClearingAndCancelReturnsToCaller() {
        var dialogs = mock(Vystorm.vystorm_core._uiMethods.dialog.DialogInterface.class);
        when(plugin.core().dialogs()).thenReturn(dialogs);
        var cancel = mock(Runnable.class);
        new ChatMenu(plugin).confirmClear(player, cancel);
        var confirm = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        verify(dialogs).confirm(any(), eq(player), anyString(), anyString(), confirm.capture(), eq(cancel), any());
        verify(plugin, never()).clearChat(any());
        confirm.getValue().run();
        verify(plugin).clearChat(player);
    }

    @Test void chestPagesReachEveryEntryAndClampAfterRemoval() {
        for (int capacity : List.of(27, 45)) {
            var entries = java.util.stream.IntStream.rangeClosed(0, capacity * 2).boxed().toList();
            var reached = new java.util.ArrayList<Integer>();
            for (int page = 0; page <= ChatMenu.clampPage(99, entries.size(), capacity); page++)
                reached.addAll(ChatMenu.pageEntries(entries, page, capacity));
            assertEquals(entries, reached);
            assertEquals(1, ChatMenu.clampPage(2, entries.size() - 1, capacity));
            assertEquals(0, ChatMenu.clampPage(1, 0, capacity));
        }
    }

    @Test void givenIgnoredList_whenEmpty_thenAddAndBackRemainAvailable() {
        var ids = PanelTesting.ids(render("ignored", ""));
        assertTrue(ids.containsAll(List.of("entries", "add-ignore", "chat")));
        assertFalse(ids.contains("unignore"));
    }

    @Test void givenModeration_whenRendered_thenClearConfirmsAndSlowModeIsNumeric() {
        when(service.slowMode(null)).thenReturn(10);
        JsonObject doc = render("moderation", "");
        assertNotNull(PanelTesting.find(doc, "clear").get("confirm"));
        assertEquals(10, PanelTesting.find(doc, "slow").get("value").getAsInt());
        deny("clearchat"); deny("slowmode"); deny("mute");
        var ids = PanelTesting.ids(render("moderation", ""));
        assertFalse(ids.contains("clear") || ids.contains("slow") || ids.contains("mutes") || ids.contains("mute-player"));
        assertTrue(ids.contains("reports"));
    }

    @Test void givenActiveMute_whenRendered_thenReasonActorDurationAndConfirmedUnmuteAreShown() {
        UUID target = UUID.randomUUID();
        when(mutes.list(anyLong())).thenReturn(List.of(new MuteStore.Mute(target, "Muted", 0, 0, "Spam", "Moderator")));
        JsonObject doc = render("mutes", "");
        assertTrue(doc.toString().contains("Spam") && doc.toString().contains("Moderator") && doc.toString().contains("until unmuted"));
        assertNotNull(PanelTesting.find(doc, "close"));
        assertNotNull(PanelTesting.find(render("mutes", "moderation"), "moderation"));
        assertNotNull(PanelTesting.find(doc, "unmute").get("confirm"));
    }

    @Test void givenReports_whenRendered_thenAllegationAndCaseNavigationAreVisible() {
        UUID id = UUID.randomUUID();
        when(store.list(anyLong())).thenReturn(List.of(report(id, false)));
        JsonObject doc = render("reports", "");
        assertNotNull(PanelTesting.find(doc, "case"));
        assertTrue(doc.toString().contains("unverified allegation") && doc.toString().contains("Reporter") && doc.toString().contains("Unverified description"));
    }

    @Test void givenCase_whenRendered_thenSummaryHistoryAndAllowedActionsExist() {
        UUID id = UUID.randomUUID();
        when(store.get(id)).thenReturn(report(id, true));
        JsonObject doc = render("report", id.toString());
        assertNull(PanelTesting.find(doc, "case-unmute"));
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("summary", "entries", "note", "status", "case-mute", "reports")));
        assertTrue(doc.toString().contains("Reopen report") && doc.toString().contains("Muted"));
        deny("mute");
        assertNull(PanelTesting.find(render("report", id.toString()), "case-mute"));
        assertNull(PanelTesting.find(render("report", id.toString()), "case-unmute"));
    }

    @Test void givenShowcase_whenRendered_thenItemCountsAndOriginalReadOnlyViewAreAvailable() {
        UUID id = UUID.randomUUID();
        ItemStack stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(Material.DIAMOND);
        when(stack.getAmount()).thenReturn(3);
        ItemStack[] contents = new ItemStack[54];
        contents[0] = stack;
        when(showcase.stored(id)).thenReturn(new Showcase.Stored("Owner", contents, System.currentTimeMillis()));
        // PlatformCompat's Bukkit item name fallback needs a registry, so provide its portable name here.
        try (var compat = mockStatic(Vystorm.vystorm_core.compat.PlatformCompat.class, CALLS_REAL_METHODS)) {
            compat.when(() -> Vystorm.vystorm_core.compat.PlatformCompat.displayName(stack)).thenReturn(Component.text("Diamond"));
            JsonObject doc = render("showcase", id.toString());
            assertTrue(doc.toString().contains("Diamond") && doc.toString().contains("Inventory slot 1") && doc.toString().contains("Read-only snapshot"));
            assertNotNull(PanelTesting.find(doc, "inventory-view"));
            assertFalse(PanelTesting.ids(doc).contains("unignore") || PanelTesting.ids(doc).contains("unmute"));
        }
    }

    @Test void givenMissingCaseOrExpiredShowcase_whenRendered_thenLocalizedEmptyScreenHasNoActions() {
        JsonObject missing = render("report", "not-a-uuid");
        assertTrue(missing.toString().contains("Report not found"));
        assertNull(PanelTesting.find(missing, "note"));
        JsonObject expired = render("showcase", UUID.randomUUID().toString());
        assertNull(PanelTesting.find(expired, "inventory-view"));
        assertFalse(expired.toString().contains("showcase-expired"));
    }

    @Test void givenRevokedPermissions_whenActionRuns_thenServiceIsNotCalled() {
        var actions = panels.actions("moderation");
        deny("clearchat");
        assertFalse(actions.run(player, "clear", "", null).success());
        verify(plugin, never()).clearChat(any());
        deny("moderate");
        assertFalse(actions.run(player, "slow", "", 30d).success());
        verify(plugin, never()).slowMode(any(), any(), anyInt());
        deny("msg");
        assertFalse(panels.actions("chat").run(player, "message", "", null).success());
        verify(menu, never()).messageDialog(any(), anyString());
    }

    @Test void givenRemovedChannelOrLostGroup_whenActionRuns_thenStaleSelectionCannotChangeFocus() {
        assertFalse(panels.actions("chat").run(player, "focus", "gone", null).success());
        assertFalse(panels.actions("chat").run(player, "focus", "party", null).success());
        verify(plugin, never()).focus(any(), any());
        assertTrue(panels.actions("chat").run(player, "focus", "local", null).success());
        verify(plugin).focus(player, settings.channel("local"));
    }

    @Test void givenStaleIgnoreOrMute_whenActionRuns_thenItDoesNotToggleOrUnmuteAnotherState() {
        String id = UUID.randomUUID().toString();
        assertFalse(panels.actions("ignored").run(player, "unignore", id, null).success());
        assertFalse(panels.actions("mutes").run(player, "unmute", id, null).success());
        verify(plugin, never()).toggleIgnore(any(), any());
        verify(plugin, never()).unmute(any(), any());
    }

    @Test void givenInvalidSlowMode_whenChanged_thenOnlyWholeSecondsWithinBoundsAreAccepted() {
        for (double value : new double[]{-1, 3601, 2.5, Double.NaN, Double.POSITIVE_INFINITY})
            assertFalse(panels.actions("moderation").run(player, "slow", "", value).success());
        verify(plugin, never()).slowMode(any(), any(), anyInt());
        assertTrue(panels.actions("moderation").run(player, "slow", "", 60d).success());
        verify(plugin).slowMode(player, null, 60);
    }

    @Test void givenReportAction_whenAllowed_thenExistingDurableWorkflowHandlesIt() {
        UUID id = UUID.randomUUID();
        when(store.get(id)).thenReturn(report(id, false));
        assertTrue(panels.actions("report").run(player, "note", id.toString(), null).success());
        verify(reports).edit(player, id, "note", 0);
        assertTrue(panels.actions("report").run(player, "case-mute", id.toString(), null).success());
        verify(reports).muteDialog(player, id);
        deny("mute");
        assertFalse(panels.actions("report").run(player, "case-unmute", id.toString(), null).success());
        verify(reports, never()).confirmAction(any(), any(), anyLong(), anyBoolean());
    }

    @Test void givenNoOpenResultOrOldCoreError_whenOpening_thenCallerCanUseChestFallback() {
        when(core.open(player, "chat", "")).thenReturn(PanelOpenResult.NONE);
        assertFalse(panels.open(player, "chat", ""));
        when(core.open(player, "chat", "")).thenThrow(new IllegalStateException("panel failure"));
        assertFalse(panels.open(player, "chat", ""));
        when(core.open(player, "ignored", "")).thenReturn(PanelOpenResult.FALLBACK);
        assertTrue(panels.open(player, "ignored", ""));
    }

    @Test void givenRegisteredPanels_whenCoreFallsBack_thenOriginalChestReceivesTheRequestedCase() {
        Map<String, PanelSpec> specs = new HashMap<>();
        doAnswer(call -> { specs.put(call.getArgument(0), call.getArgument(1)); return null; }).when(core).register(anyString(), any());
        panels.register();
        assertEquals(ChatPanels.NAMES.size(), specs.size());
        assertEquals(1, specs.values().stream().filter(s -> s.menuCategory() != null).count());
        UUID id = UUID.randomUUID();
        when(core.open(player, "report", id.toString())).thenReturn(PanelOpenResult.FALLBACK);
        panels.open(player, "report", id.toString());
        specs.get("report").fallback().accept(player);
        verify(reports).detailChest(player, id, 0);
        specs.get("chat").fallback().accept(player);
        verify(menu).openChest(player);
        deny("moderate");
        assertFalse(specs.get("report").access().test(player));
        specs.get("report").fallback().accept(player);
        verify(reports, times(1)).detailChest(player, id, 0);
    }

    @Test void givenPartialRegistrationFailure_whenRegistering_thenEarlierPanelsAreRemoved() {
        doThrow(new IllegalStateException("panel failure")).when(core).register(eq("mutes"), any());
        assertThrows(IllegalStateException.class, panels::register);
        verify(core).unregister("chat");
        verify(core).unregister("ignored");
        verify(core).unregister("moderation");
        verify(core).unregister("mutes");
    }

    @Test void givenReportHistoryPage_whenCoreFallsBack_thenChestKeepsThatPage() {
        Map<String, PanelSpec> specs = new HashMap<>();
        doAnswer(call -> { specs.put(call.getArgument(0), call.getArgument(1)); return null; }).when(core).register(anyString(), any());
        panels.register();
        UUID id = UUID.randomUUID();
        String arg = id + ":2";
        when(core.open(player, "report", arg)).thenReturn(PanelOpenResult.FALLBACK);
        assertTrue(panels.open(player, "report", arg));
        specs.get("report").fallback().accept(player);
        verify(reports).detailChest(player, id, 2);
        when(store.get(id)).thenReturn(report(id, false));
        assertNotNull(PanelTesting.find(render("report", arg), "note"));
        panels.forget(playerId);
        specs.get("report").fallback().accept(player);
        verify(reports, times(1)).detailChest(any(), any(), anyInt());
    }

    @Test void givenKeywords_whenRendered_thenListRemoveAddPauseTestAndBackExist() {
        assertTrue(profile.addKeyword("Iron golem", 10));
        JsonObject doc = render("keywords", "");
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("summary", "entries", "keyword-remove", "keyword-add", "keyword-add-text",
                "keyword-alerts", "keyword-test", "keyword-test-text", "chat")), doc.toString());
        assertTrue(doc.toString().contains("Iron golem") && doc.toString().contains("1/10"), doc.toString());
        assertTrue(PanelTesting.find(doc, "keyword-alerts").get("value").getAsBoolean());
        assertTrue(PanelTesting.ids(render("chat", "")).contains("keywords"));
        deny("keywords");
        assertFalse(PanelTesting.ids(render("chat", "")).contains("keywords"));
        assertNull(PanelTesting.find(render("keywords", ""), "keyword-add"));
    }

    @Test void givenKeywordActions_whenRun_thenTheyChangeTheProfileLikeTheCommands() {
        var actions = panels.actions("keywords");
        assertTrue(actions.run(player, "keyword-add", "", "Iron  golem ").success());
        assertEquals(List.of("Iron golem"), profile.keywords());
        assertFalse(actions.run(player, "keyword-add", "", "iron golem").success(), "duplicates are refused");
        assertFalse(actions.run(player, "keyword-add", "", "x").success(), "too short");
        var hit = actions.run(player, "keyword-test", "", "look, an IRON GOLEM");
        assertTrue(hit.success());
        assertEquals(lang.plain("en", "keyword-test-hit", "keyword", "Iron golem"), hit.message());
        assertTrue(actions.run(player, "keyword-alerts", "", false).success());
        assertFalse(profile.keywordAlerts());
        assertTrue(actions.run(player, "keyword-alerts", "", true).success());
        assertTrue(profile.keywordAlerts());
        assertTrue(actions.run(player, "keyword-remove", "Iron golem", null).success());
        assertTrue(profile.keywords().isEmpty());
        assertFalse(actions.run(player, "keyword-remove", "Iron golem", null).success(), "a second click finds nothing");
        deny("keywords");
        assertFalse(actions.run(player, "keyword-add", "", "Creeper").success());
        assertTrue(profile.keywords().isEmpty());
    }

    @Test void givenKeywordScreen_whenCoreFallsBack_thenTheKeywordChestOpens() {
        Map<String, PanelSpec> specs = new HashMap<>();
        doAnswer(call -> { specs.put(call.getArgument(0), call.getArgument(1)); return null; }).when(core).register(anyString(), any());
        panels.register();
        specs.get("keywords").fallback().accept(player);
        verify(menu).keywordsChest(player);
        deny("keywords");
        specs.get("keywords").fallback().accept(player);
        verify(menu, times(1)).keywordsChest(player);
    }

    @Test void givenKeywordLabels_whenTranslated_thenEveryTileAndButtonFitsFourteenCharacters() {
        List<String> keys = List.of("panel.keywords", "panel.keyword-add", "panel.keyword-phrase", "panel.keyword-remove", "panel.keyword-alerts",
                "panel.keyword-test", "panel.keyword-sample", "menu.keywords", "menu.keyword-add", "menu.keyword-alerts-on",
                "menu.keyword-alerts-off", "menu.keyword-test");
        for (String code : ChatPanelTest.LANGUAGES) for (String key : keys) {
            String text = lang.plain(code, key);
            assertFalse(text.isBlank() || text.equals(key), code + " " + key);
            assertTrue(text.codePointCount(0, text.length()) <= 14, code + " " + key + ": " + text);
        }
    }

    @Test void givenFieldLabelsAndTabs_whenTranslated_thenTheyFitTheirScreenCells() {
        // Core screens cut key/value labels above ~11 letters and tab captions must stay short
        List<String> fields = List.of("panel.audience", "panel.shortcut", "panel.command", "panel.cost", "panel.slow", "history.from",
                "history.message", "dialog.mute-reason", "panel.by", "panel.case-id", "panel.reporter", "panel.created", "panel.state",
                "panel.muted", "panel.note", "panel.item", "panel.amount", "panel.keyword-count");
        for (String code : ChatPanelTest.LANGUAGES) {
            for (String key : fields) {
                String text = lang.plain(code, key);
                assertFalse(text.isBlank() || text.equals(key), code + " " + key);
                assertTrue(text.codePointCount(0, text.length()) <= 11, code + " " + key + ": " + text);
            }
            for (String key : List.of("panel.channels", "panel.personal", "chat-hub")) {
                String text = lang.plain(code, key);
                assertTrue(!text.equals(key) && text.codePointCount(0, text.length()) <= 10, code + " " + key + ": " + text);
            }
        }
    }

    @Test void givenScreens_whenRendered_thenOnlyTheMainActionIsPrimaryAndDestructiveOnesAreDanger() {
        JsonObject chat = render("chat", "");
        assertEquals("primary", PanelTesting.find(chat, "message").get("style").getAsString());
        assertFalse(PanelTesting.find(chat, "settings").has("style") && "primary".equals(PanelTesting.find(chat, "settings").get("style").getAsString()));
        assertTrue(PanelTesting.ids(chat).indexOf("settings") < PanelTesting.ids(chat).indexOf("announcements"), "staff tools come last");
        assertFalse(chat.toString().contains("Channels, private messages"), "no subtitle repeating the tabs");
        JsonObject moderation = render("moderation", "");
        var ids = PanelTesting.ids(moderation);
        assertTrue(ids.indexOf("mute-player") < ids.indexOf("slow") && ids.indexOf("slow") < ids.indexOf("clear"), ids.toString());
        assertEquals("primary", PanelTesting.find(moderation, "mute-player").get("style").getAsString());
        assertEquals("danger", PanelTesting.find(moderation, "clear").get("style").getAsString());
        assertFalse(moderation.toString().contains("Manage chat and review"));
    }

    @Test void givenEmojis_whenButtonPressed_thenTheListIsSentAndItHidesWhenSwitchedOff() {
        assertTrue(PanelTesting.ids(render("chat", "")).contains("emojis"));
        assertTrue(panels.actions("chat").run(player, "emojis", "", null).success());
        deny("emoji");
        assertFalse(PanelTesting.ids(render("chat", "")).contains("emojis"));
        assertFalse(panels.actions("chat").run(player, "emojis", "", null).success());
    }

    @Test void givenDeniedScreen_whenOpened_thenNoPanelOrFallbackIsRequested() {
        deny("mute");
        assertTrue(panels.open(player, "mutes", ""));
        verifyNoInteractions(core);
        verify(menu, never()).mutesChest(any(), anyBoolean(), anyInt());
    }

    // ---- history screen (1.24.0)

    private void historyOn() {
        YamlConfiguration on = new YamlConfiguration();
        on.set("chat-history.enabled", true);
        try (var in = getClass().getResourceAsStream("/config.yml")) {
            var yaml = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
            yaml.set("chat-history.enabled", true);
            settings = new Settings(yaml, Logger.getLogger("ChatPanelsTest"));
        } catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
        when(service.settings()).thenReturn(settings);
        when(plugin.focus(player)).thenReturn(settings.defaultChannel());
        when(profiles.cached(playerId)).thenReturn(profile);
        ChatHistory history = new ChatHistory();
        when(plugin.history()).thenReturn(history);
    }

    @Test void givenHistoryScreenOff_whenOpenedOrRun_thenItIsRefusedAndTheChatMenuHasNoButton() {
        when(plugin.off(Settings.Feature.CHAT_HISTORY)).thenReturn(true);
        assertNull(PanelTesting.find(render("history", ""), "entries"));
        assertFalse(PanelTesting.ids(render("chat", "")).contains("history"));
        assertFalse(panels.actions("history").run(player, "history-channel", "global", null).success());
    }

    @Test void givenHistoryScreenOn_whenRendered_thenLinesChannelButtonsAndTheWriteButtonShow() {
        historyOn();
        ChatHistory history = plugin.history();
        history.add(playerId, new ChatHistory.Entry(1000, "global", "Ann", "hello there", false, false), "trade");
        history.add(playerId, new ChatHistory.Entry(2000, "global", "Bob", "hey @me", true, false), "trade");
        history.add(playerId, new ChatHistory.Entry(3000, "local", "Cy", "anyone here", false, false), "trade");
        assertEquals(1, history.unread(playerId, "local"));
        JsonObject doc = render("history", "");
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("entries", "choice-tabs", "history-write")), doc.toString());
        for (String tab : List.of("Global", "Local", "Private")) assertTrue(doc.toString().contains(tab), "a tab for " + tab + ": " + doc);
        assertTrue(doc.toString().contains("Cy: anyone here") || doc.toString().contains("Bob: "), "lines of the opened channel show: " + doc);
        assertTrue(PanelTesting.ids(render("chat", "")).contains("history"), "the chat menu links to the screen");
        assertEquals(0, history.unread(playerId, settings.defaultChannel().id()), "the opened channel is read");
    }

    @Test void givenChannelButton_whenPressed_thenThatChannelShowsAndCountsClear() {
        historyOn();
        ChatHistory history = plugin.history();
        history.add(playerId, new ChatHistory.Entry(3000, "local", "Cy", "anyone here", false, false), "global");
        var actions = panels.actions("history");
        assertTrue(actions.run(player, "history-channel", "local", null).success());
        JsonObject doc = render("history", "");
        assertTrue(doc.toString().contains("Cy: anyone here"), doc.toString());
        assertEquals(0, history.unread(playerId, "local"));
        assertFalse(actions.run(player, "history-channel", "no-such-channel", null).success(), "unknown ids are stale");
        assertFalse(actions.run(player, "history-channel", "party", null).success(), "group channels need membership");
    }

    @Test void givenWriteButton_whenPressed_thenTheTextInputOpensForTheChosenChannelAndPrivateTab() {
        historyOn();
        var actions = panels.actions("history");
        assertTrue(actions.run(player, "history-write", "local", null).success());
        verify(menu).sendOnce(eq(player), eq(settings.channel("local")), any(Runnable.class));
        var messages = plugin.messages();
        UUID partner = UUID.randomUUID();
        when(messages.partner(playerId)).thenReturn(partner);
        assertTrue(actions.run(player, "history-write", ChatHistory.PM, null).success());
        verify(menu).replyDialog(player, partner);
        when(messages.partner(playerId)).thenReturn(null);
        assertTrue(actions.run(player, "history-write", ChatHistory.PM, null).success());
        verify(menu).messageDialog(player, "");
        deny("channel.staff");
        assertFalse(actions.run(player, "history-write", "staff", null).success(), "a channel the player cannot read is not offered");
    }

    @Test void givenHistoryScreenWithoutCore_whenFallbackRuns_thenNothingExtraHappens() {
        historyOn();
        Map<String, PanelSpec> specs = new HashMap<>();
        doAnswer(call -> { specs.put(call.getArgument(0), call.getArgument(1)); return null; }).when(core).register(anyString(), any());
        panels.register();
        specs.get("history").fallback().accept(player);
        verifyNoInteractions(menu);
        verify(player, never()).sendMessage(any(net.kyori.adventure.text.Component.class));
    }
}
