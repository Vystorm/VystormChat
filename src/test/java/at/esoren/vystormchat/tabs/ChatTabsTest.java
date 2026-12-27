package at.esoren.vystormchat.tabs;

import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.Visibility;
import at.esoren.vystormchat.history.ChatDock;
import at.esoren.vystormchat.history.ChatHistory;
import at.esoren.vystormchat.network.ChatNetwork;
import at.esoren.vystormchat.profile.PlayerState;
import at.esoren.vystormchat.testing.TestChannels;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.DockColor;
import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** Verifies chat tabs behavior. Runs on any thread with isolated fixtures. */
class ChatTabsTest {
    static final String GLOBAL = TabBook.channelKey("global"), TRADE = TabBook.channelKey("trade");

    static String plain(Component c) { return PlainTextComponentSerializer.plainText().serialize(c); }

    // ------------------------------------------------------------------ tab model

    @Test
    void givenANewBook_thenAllIsSelectedAndNothingIsUnread() {
        TabBook book = new TabBook();
        assertEquals(TabBook.ALL, book.selected());
        assertEquals(0, book.unreadTotal());
        assertEquals(TabBook.Mark.SELECTED, book.mark(TabBook.ALL));
        assertEquals(TabBook.Mark.IDLE, book.mark(GLOBAL));
    }

    @Test
    void givenAllSelected_whenChannelLinesArrive_thenTheyAreShownAndCountAsRead() {
        TabBook book = new TabBook();
        TabBook.Arrival arrival = book.arrive(Set.of(TRADE), false, false, false, true, true, 999);
        assertTrue(arrival.visible());
        assertFalse(arrival.unread());
        assertEquals(0, book.unread(TRADE));
    }

    @Test
    void givenATabSelected_whenOtherChannelsWrite_thenTheFilterHidesThemAndTheirTabsBlink() {
        TabBook book = new TabBook();
        book.select(TRADE);
        TabBook.Arrival global = book.arrive(Set.of(GLOBAL), false, false, false, true, true, 999);
        assertFalse(global.visible(), "filter: only the trade tab's lines");
        assertTrue(global.unread());
        assertEquals(1, book.unread(GLOBAL));
        assertEquals(TabBook.Mark.UNREAD, book.mark(GLOBAL));
        assertTrue(book.arrive(Set.of(TRADE), false, false, false, true, true, 999).visible());
        assertEquals(0, book.unread(TRADE), "lines of the selected tab are read");
        assertTrue(book.arrive(Set.of(GLOBAL), false, false, true, true, true, 999).visible(), "own lines always show");
        assertEquals(1, book.unread(GLOBAL), "own lines never count");
    }

    @Test
    void givenTheFilterOff_whenOtherChannelsWrite_thenEverythingShowsButTabsStillCount() {
        TabBook book = new TabBook();
        book.select(TRADE);
        TabBook.Arrival arrival = book.arrive(Set.of(GLOBAL), false, false, false, false, true, 999);
        assertTrue(arrival.visible());
        assertEquals(1, book.unread(GLOBAL));
    }

    @Test
    void givenATabSelected_whenAMentionOrPrivateMessageArrives_thenItShowsAndItsTabBlinksStronger() {
        TabBook book = new TabBook();
        book.select(TRADE);
        assertTrue(book.arrive(Set.of(GLOBAL), false, true, false, true, true, 999).visible(), "mentions always show");
        assertEquals(TabBook.Mark.MENTION, book.mark(GLOBAL));
        book.openPm("Bob", 3);
        assertTrue(book.arrive(Set.of(TabBook.pmKey("Bob")), true, false, false, true, true, 999).visible());
        assertEquals(TabBook.Mark.MENTION, book.mark(TabBook.pmKey("Bob")));
        assertFalse(book.arrive(Set.of(GLOBAL), false, true, false, true, false, 999).visible(), "always-show-private off");
    }

    @Test
    void givenAllSelected_whenAPrivateMessageArrives_thenThePrivateTabStillBlinks() {
        TabBook book = new TabBook();
        book.openPm("Bob", 3);
        assertTrue(book.arrive(Set.of(TabBook.pmKey("Bob")), true, false, false, true, true, 999).unread());
        assertEquals(TabBook.Mark.MENTION, book.mark(TabBook.pmKey("bob")));
    }

    @Test
    void givenUnreadTabs_whenOneIsSelected_thenItIsReadAndAllClearsChannelsButKeepsPrivateTabs() {
        TabBook book = new TabBook();
        book.select(TRADE);
        book.arrive(Set.of(GLOBAL), false, false, false, true, true, 999);
        book.openPm("Bob", 3);
        book.arrive(Set.of(TabBook.pmKey("Bob")), true, false, false, true, true, 999);
        book.select(GLOBAL);
        assertEquals(0, book.unread(GLOBAL));
        assertEquals(TabBook.Mark.SELECTED, book.mark(GLOBAL));
        book.arrive(Set.of(TRADE), false, false, false, true, true, 999);
        book.select(TabBook.ALL);
        assertEquals(0, book.unread(TRADE));
        assertEquals(1, book.unread(TabBook.pmKey("Bob")), "private tabs keep blinking in All");
    }

    @Test
    void givenUnreadCounts_whenManyArrive_thenTheyStopAtTheCap() {
        TabBook book = new TabBook();
        book.select(TRADE);
        for (int i = 0; i < 20; i++) book.arrive(Set.of(GLOBAL), false, false, false, true, true, 5);
        assertEquals(5, book.unread(GLOBAL));
    }

    @Test
    void givenPrivateTabs_whenMoreThanTheLimitOpen_thenTheOldestReadOneCloses() {
        TabBook book = new TabBook();
        assertTrue(book.openPm("Ann", 2));
        assertFalse(book.openPm("Ann", 2), "same player: no new tab");
        assertTrue(book.openPm("Bob", 2));
        book.arrive(Set.of(TabBook.pmKey("Ann")), true, false, false, true, true, 999); // Ann unread
        assertTrue(book.openPm("Cid", 2));
        assertEquals(List.of("Ann", "Cid"), book.pmNames(), "Bob was read and goes first");
    }

    @Test
    void givenTheSelectedPrivateTab_whenItCloses_thenAllIsSelected() {
        TabBook book = new TabBook();
        book.openPm("Bob", 3);
        book.select(TabBook.pmKey("Bob"));
        assertTrue(book.closePm(TabBook.pmKey("Bob")));
        assertEquals(TabBook.ALL, book.selected());
        assertFalse(book.closePm(TabBook.pmKey("Bob")));
    }

    @Test
    void givenTheTabLine_whenLinesArrive_thenItIsSentAgainOnlyWhenDueAndNotTooOften() {
        TabBook book = new TabBook();
        book.lineSent(0);
        assertFalse(book.due(100_000, 3, 20_000), "nothing changed");
        book.arrive(Set.of(GLOBAL), false, false, false, true, true, 999); // read in All: shown, no blink
        book.touch();
        assertFalse(book.due(100_000, 3, 20_000), "only one line since");
        book.arrive(Set.of(GLOBAL), false, false, false, true, true, 999);
        book.arrive(Set.of(GLOBAL), false, false, false, true, true, 999);
        assertTrue(book.due(100_000, 3, 20_000));
        assertFalse(book.due(10_000, 3, 20_000), "too soon after the last line");
        book.lineSent(100_000);
        assertEquals(0, book.linesSince());
        book.select(TRADE);
        book.lineSent(100_000);
        book.arrive(Set.of(GLOBAL), false, false, false, true, true, 999); // hidden, starts to blink
        assertTrue(book.due(130_000, 3, 20_000), "a tab that starts blinking brings the line back");
        book.lineSent(130_000);
        book.arrive(Set.of(GLOBAL), false, false, false, true, true, 999);
        assertFalse(book.due(200_000, 3, 20_000), "it already blinks, and the line was not pushed away");
    }

    // ------------------------------------------------------------------ routing of the next message

    @Test
    void givenAPrivateTab_whenTheNextMessageIsTyped_thenItGoesToThatPlayerUnlessAChannelPrefixIsUsed() {
        Map<String, Channel> channels = TestChannels.parse("channels:\n  global:\n    quick-prefix: \"!\"\n  trade:\n    quick-prefix: \"$ \"\n");
        assertEquals("hello", ChatTabs.privateText("Bob", channels.values(), true, "hello"));
        assertNull(ChatTabs.privateText("Bob", channels.values(), true, "!hi all"), "quick prefix: into the channel");
        assertNull(ChatTabs.privateText("Bob", channels.values(), true, "$ sell"), "quick prefix: into the channel");
        assertEquals("!not a prefix", ChatTabs.privateText("Bob", channels.values(), true, "\\!not a prefix"), "escaped prefix stays private");
        assertEquals("!x", ChatTabs.privateText("Bob", channels.values(), false, "!x"), "prefixes off: everything private");
        assertNull(ChatTabs.privateText(null, channels.values(), true, "hello"), "no private tab: channels");
    }

    // ------------------------------------------------------------------ the tab line

    private static ChatTabs.Tab tab(String key, String label, TabBook.Mark mark, int unread, boolean closable) {
        return new ChatTabs.Tab(key, label, "*", NamedTextColor.AQUA, mark, unread, closable, Component.text("hover " + label));
    }

    @Test
    void givenTabs_whenTheLineIsBuilt_thenEachTabRunsItsCommandAndTheSelectedOneIsMarked() {
        Component line = TabLine.line(List.of(tab("all", "All", TabBook.Mark.SELECTED, 0, false),
                tab(TRADE, "Trade", TabBook.Mark.UNREAD, 3, false),
                tab(GLOBAL, "Global", TabBook.Mark.MENTION, 2, false),
                tab(TabBook.pmKey("Bob"), "Bob", TabBook.Mark.IDLE, 0, true)), Component.text("close"), true);
        assertEquals("* All * Trade 3 * Global 2! * Bob ✕", plain(line));
        List<Component> parts = line.children();
        TextComponent all = (TextComponent) parts.get(0);
        assertEquals(ClickEvent.runCommand("/vchat tab all"), all.clickEvent());
        assertTrue(all.children().getFirst().hasDecoration(TextDecoration.BOLD));
        Component trade = parts.get(2);
        assertEquals(ClickEvent.runCommand("/vchat tab c.trade"), trade.clickEvent());
        assertEquals(ChatTabs.BLINK_UNREAD, trade.children().get(1).color(), "unread: blink marker colour");
        assertEquals(ChatTabs.BLINK_MENTION, parts.get(4).children().get(1).color(), "mention: stronger marker");
        Component close = parts.get(parts.size() - 1);
        assertEquals(ClickEvent.runCommand("/vchat tab x.bob"), close.clickEvent());
    }


    private static ChatTabs.Tab realTab(String key, String label, String icon, TabBook.Mark mark, int unread, boolean closable) {
        return new ChatTabs.Tab(key, label, icon, NamedTextColor.AQUA, mark, unread, closable, Component.text("hover " + label));
    }

    private static List<ChatTabs.Tab> crowded(int privates) {
        List<ChatTabs.Tab> l = new java.util.ArrayList<>(List.of(
                realTab("all", "All", "★", TabBook.Mark.SELECTED, 0, false),
                realTab(GLOBAL, "Global", "☄", TabBook.Mark.IDLE, 0, false),
                realTab("c.local", "Local", "⌂", TabBook.Mark.UNREAD, 3, false),
                realTab(TRADE, "Trade", "⚖", TabBook.Mark.IDLE, 0, false),
                realTab("c.support", "Support", "✚", TabBook.Mark.IDLE, 0, false),
                realTab("c.discord", "Discord", "☎", TabBook.Mark.IDLE, 0, false)));
        for (int i = 0; i < privates; i++)
            l.add(realTab(TabBook.pmKey("Player" + i), "Player" + i, "✉", i == 0 ? TabBook.Mark.MENTION : TabBook.Mark.IDLE, i == 0 ? 2 : 0, true));
        return l;
    }

    @Test
    void givenFiveChannelsAndAPrivateTab_whenFitted_thenOneLineWithTheSelectedNameFull() {
        List<ChatTabs.Tab> fitted = TabLine.fit(crowded(1), TabLine.LINE_WIDTH);
        assertTrue(TabLine.lineWidth(fitted) <= TabLine.LINE_WIDTH, "width " + TabLine.lineWidth(fitted));
        assertEquals("All", fitted.get(0).label());
        assertEquals(7, fitted.size());
        assertFalse(plain(TabLine.line(crowded(1), Component.text("c"), true)).contains("▶"));
    }

    @Test
    void givenRoom_whenFitted_thenNothingChanges() {
        List<ChatTabs.Tab> few = List.of(realTab("all", "All", "★", TabBook.Mark.SELECTED, 0, false), realTab(GLOBAL, "Global", "☄", TabBook.Mark.IDLE, 0, false));
        assertEquals(few, TabLine.fit(few, TabLine.LINE_WIDTH));
    }

    @Test
    void givenManyPrivateTabs_whenFitted_thenTheyFoldIntoOneMoreTabAndAlwaysFit() {
        for (int n = 1; n <= 12; n++) {
            List<ChatTabs.Tab> fitted = TabLine.fit(crowded(n), TabLine.LINE_WIDTH);
            assertTrue(TabLine.lineWidth(fitted) <= TabLine.LINE_WIDTH, n + " privates: width " + TabLine.lineWidth(fitted));
        }
        List<ChatTabs.Tab> fitted = TabLine.fit(crowded(8), TabLine.LINE_WIDTH);
        ChatTabs.Tab more = fitted.stream().filter(t -> t.label().startsWith("+")).findFirst().orElseThrow();
        assertEquals("✉", more.icon());
        assertEquals("+" + (8 - fitted.stream().filter(ChatTabs.Tab::closable).count()), more.label());
    }

    @Test
    void givenAMentionInAFoldedTab_thenTheMoreTabCarriesIt() {
        List<ChatTabs.Tab> l = crowded(8);
        l.set(13, realTab(TabBook.pmKey("Player7"), "Player7", "✉", TabBook.Mark.MENTION, 1, true));
        ChatTabs.Tab more = TabLine.fit(l, TabLine.LINE_WIDTH).stream().filter(t -> t.label().startsWith("+")).findFirst().orElseThrow();
        assertEquals(TabBook.Mark.MENTION, more.mark());
    }

    @Test
    void givenASelectedPrivateTab_whenFolded_thenItStaysVisible() {
        List<ChatTabs.Tab> l = crowded(8);
        l.set(8, realTab(TabBook.pmKey("Player2"), "Player2", "✉", TabBook.Mark.SELECTED, 0, true));
        List<ChatTabs.Tab> fitted = TabLine.fit(l, TabLine.LINE_WIDTH);
        assertTrue(fitted.stream().anyMatch(t -> t.mark() == TabBook.Mark.SELECTED && t.label().equals("Player2")));
    }

    @Test
    void givenDefaultFontAdvances_thenWidthsMatchMinecraft() {
        assertEquals(6 * 3, TabLine.width("ABC", false));
        assertEquals(2 + 3 + 5 + 4, TabLine.width("ilft", false));
        assertEquals(6 * 3 + 3, TabLine.width("ABC", true));
        assertEquals(4, TabLine.width(" ", true));
    }
    @Test
    void givenBlinkOff_whenTheLineIsBuilt_thenUnreadTabsUsePlainGoldAndRed() {
        Component line = TabLine.line(List.of(tab(TRADE, "Trade", TabBook.Mark.UNREAD, 1, false), tab(GLOBAL, "Global", TabBook.Mark.MENTION, 1, false)),
                Component.text("close"), false);
        assertEquals(NamedTextColor.GOLD, line.children().get(0).children().get(1).color());
        assertEquals(NamedTextColor.RED, line.children().get(2).children().get(1).color());
    }

    @Test
    void givenTheBlinkMarkers_thenTheyMatchTheShaderPatchAndAvoidCoreMarkers() {
        // red 247 with exact green/blue: the chat blink branch; shadow red (247 & 0xFC) >> 2 = 61 hits no Core marker (1..3)
        assertEquals(0xF7C801, ChatTabs.BLINK_UNREAD.value());
        assertEquals(0xF75002, ChatTabs.BLINK_MENTION.value());
        assertTrue(((0xF7 & 0xFC) >> 2) > 3);
    }

    @Test
    void givenTabsAsDockTabs_whenMirrored_thenUnreadAlternatesAndSelectedIsFocused() {
        ChatTabs.Tab unread = tab(TRADE, "Trade", TabBook.Mark.UNREAD, 2, false);
        assertEquals(DockColor.WHITE, ChatDock.mirror(unread, true, true).colour());
        assertEquals(DockColor.GOLD, ChatDock.mirror(unread, false, true).colour());
        assertEquals(DockColor.GOLD, ChatDock.mirror(unread, true, false).colour(), "blink off: steady");
        assertEquals(DockColor.RED, ChatDock.mirror(tab(GLOBAL, "Global", TabBook.Mark.MENTION, 1, false), true, true).colour());
        ChatDock.Tab selected = ChatDock.mirror(tab(GLOBAL, "Global", TabBook.Mark.SELECTED, 0, false), true, true);
        assertTrue(selected.focused());
        assertEquals("Glob", selected.label());
        assertEquals(2, ChatDock.mirror(unread, true, true).unread());
    }

    // ------------------------------------------------------------------ replay filter

    @Test
    void givenHistoryLines_whenATabIsChosen_thenOnlyItsLinesAreReplayed() {
        ChatHistory.Entry global = new ChatHistory.Entry(1, "global", "Ann", "hi", false, false);
        ChatHistory.Entry pm = new ChatHistory.Entry(2, ChatHistory.PM, "Bob", "psst", false, false);
        Channel discord = TestChannels.one("scope: global").withoutForward();
        assertTrue(ChatTabs.matches(TabBook.ALL, global, null));
        assertTrue(ChatTabs.matches(TabBook.ALL, pm, null));
        assertTrue(ChatTabs.matches(GLOBAL, global, null));
        assertFalse(ChatTabs.matches(TRADE, global, null));
        assertFalse(ChatTabs.matches(GLOBAL, pm, null));
        assertTrue(ChatTabs.matches(TabBook.pmKey("bob"), pm, null));
        assertFalse(ChatTabs.matches(TabBook.pmKey("ann"), pm, null));
        assertFalse(ChatTabs.matches(TabBook.DISCORD, global, discord), "discord tab = the bridged channel (test)");
        assertTrue(ChatTabs.matches(TabBook.DISCORD, new ChatHistory.Entry(3, "test", "Zed", "from discord", false, false), discord));
    }

    // ------------------------------------------------------------------ custom channels and config

    @Test
    void givenACustomChannel_whenIconsAreConfigured_thenTheConfiguredIconWinsAndOthersFollowTheirScope() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("icons.guild", "♛");
        config.set("icons.toolong", "abcdef");
        Map<String, String> icons = ChatTabs.parseIcons(config.getConfigurationSection("icons"));
        assertEquals("♛", icons.get("guild"));
        assertFalse(icons.containsKey("toolong"), "more than two symbols are ignored");
        Map<String, Channel> channels = TestChannels.parse("""
                channels:
                  guild:
                    display-name: "Guild"
                    color: "#55ff55"
                    scope: city
                    read-permission: "guild.read"
                    write-permission: "guild.write"
                  shout:
                    scope: local
                    radius: 250
                  net:
                    scope: network
                """);
        assertEquals(Channel.Scope.CITY, channels.get("guild").scope());
        assertEquals("guild.write", channels.get("guild").writePermission());
        assertEquals(250, channels.get("shout").radius());
        assertEquals(Channel.Scope.NETWORK, channels.get("net").scope());
        assertEquals("☘", ChatTabs.defaultIcon(channels.get("shout")));
        assertEquals("☁", ChatTabs.defaultIcon(channels.get("net")));
        assertEquals("♜", ChatTabs.defaultIcon(channels.get("guild")));
        assertEquals(NamedTextColor.GREEN.value(), TabLine.colour("&a").value());
        assertEquals(0x55ff55, TabLine.colour("#55ff55").value());
    }

    @Test
    void givenNetworkScope_thenItReachesEveryoneLikeGlobal() {
        Channel net = TestChannels.one("scope: network");
        PlayerState a = new PlayerState(UUID.randomUUID(), "a", Component.text("a"), UUID.randomUUID(), "world", 0, 0, 0, List.of(), null, null, null, null, null, null, "", "", "", 0);
        PlayerState b = new PlayerState(UUID.randomUUID(), "b", Component.text("b"), UUID.randomUUID(), "nether", 9999, 0, 0, List.of(), null, null, null, null, null, null, "", "", "", 0);
        assertTrue(Visibility.inScope(net, a, b));
    }

    @Test
    void givenSwitches_thenTabsAreOnAndNetworkChatIsOffInOldAndShippedConfigsAndNetworkChatAddsAChannel() {
        Settings old = new Settings(YamlConfiguration.loadConfiguration(new File("src/test/resources/config-1.16.yml")), Logger.getLogger("test"));
        assertTrue(old.active(Settings.Feature.CHAT_TABS));
        assertFalse(old.active(Settings.Feature.NETWORK_CHAT));
        YamlConfiguration shipped = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        Settings fresh = new Settings(shipped, Logger.getLogger("test"));
        assertTrue(fresh.active(Settings.Feature.CHAT_TABS));
        assertFalse(fresh.channels.containsKey("network"), "no network channel while network chat is off");
        assertTrue(shipped.getBoolean("chat-tabs.filter"));
        assertEquals(8, shipped.getInt("chat-tabs.replay-lines"));
        shipped.set("network-chat.enabled", true);
        Settings networked = new Settings(shipped, Logger.getLogger("test"));
        assertEquals(Channel.Scope.NETWORK, networked.channels.get("network").scope());
    }

    @Test
    void givenSevenLanguages_thenEveryTabTextExistsAndChineseIsChinese() {
        List<String> keys = List.of("tabs.all", "tabs.discord", "tabs.hover-all", "tabs.hover-channel", "tabs.hover-read-only", "tabs.hover-unread",
                "tabs.hover-private", "tabs.hover-close", "tabs.header", "tabs.empty", "tabs.unknown", "tabs.private-offline", "tabs.line-switch",
                "tabs.line-copy", "switches.chat-tabs", "switches.network-chat", "switch-names.chat-tabs", "switch-names.network-chat");
        for (String code : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String key : keys) assertFalse(lang.getString(key, "").isBlank(), code + " " + key);
        }
        YamlConfiguration zh = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/zh_cn.yml"));
        assertTrue(zh.getString("tabs.all").codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN));
    }

    // ------------------------------------------------------------------ network wire

    @Test
    void givenANetworkLine_whenEncodedAndDecoded_thenItArrivesUnchangedAndGarbageIsDropped() {
        UUID sender = UUID.randomUUID();
        ChatNetwork.Message message = new ChatNetwork.Message("network", "lobby", sender, "Ann", "hello <red>world</red>");
        ChatNetwork.Message back = ChatNetwork.decode(ChatNetwork.encode(message));
        assertEquals(message, back);
        assertNull(ChatNetwork.decode(new byte[] { 9, 9, 9 }));
        assertNull(ChatNetwork.decode(null));
        byte[] bad = ChatNetwork.encode(new ChatNetwork.Message("Bad Id!", "x", sender, "Ann", "hi"));
        assertNull(ChatNetwork.decode(bad), "channel ids follow the config grammar");
        byte[] empty = ChatNetwork.encode(new ChatNetwork.Message("network", "x", sender, "Ann", "\u0007"));
        assertNull(ChatNetwork.decode(empty), "control characters only: nothing to show");
        String longText = "x".repeat(2000);
        assertEquals(ChatNetwork.MAX_TEXT, ChatNetwork.decode(ChatNetwork.encode(new ChatNetwork.Message("network", "x", sender, "Ann", longText))).text().length());
    }
}
