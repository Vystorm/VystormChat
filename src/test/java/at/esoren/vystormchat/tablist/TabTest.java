package at.esoren.vystormchat.tablist;

import at.esoren.vystormchat.Settings;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** The tab list module: sorting and grouping, the roster of other servers, the wire format, entry lifecycle, switches. Runs on any thread with isolated fixtures. */
class TabTest {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private static String plain(Component component) { return PLAIN.serialize(component); }

    private static UUID id(int n) { return new UUID(0, n); }

    private static TabEntry local(int n, String name, String group, String world) { return new TabEntry(id(n), name, group, "", "", "main", world, 20, false); }

    private static TabEntry remote(int n, String name, String group, String server, String world) { return new TabEntry(id(n), name, group, "", "", server, world, 20, true); }

    private static TabConfig config(String yaml) {
        YamlConfiguration section = new YamlConfiguration();
        try { section.loadFromString(yaml); } catch (Exception broken) { throw new AssertionError(broken); }
        return TabConfig.parse(section);
    }

    private static List<String> names(List<TabLayout.Row> rows) {
        List<String> out = new ArrayList<>();
        for (TabLayout.Row row : rows) out.add(row.kind() == TabLayout.Kind.PLAYER ? row.entry().name() : "#" + row.kind() + ":" + row.server() + ":" + row.world() + ":" + row.count());
        return out;
    }

    private static boolean has(Component component, java.util.function.Predicate<Component> test) {
        if (test.test(component)) return true;
        for (Component child : component.children()) if (has(child, test)) return true;
        return false;
    }

    // ------------------------------------------------------------------ sorting and grouping

    @Nested class Layout {
        @Test void givenRankOrder_whenSorted_thenRanksComeFirstThenNamesIgnoringCase() {
            TabConfig config = config("rank-order: [owner, mod]\nsort: [rank, name]\n");
            List<TabLayout.Row> rows = TabLayout.arrange(List.of(local(1, "zed", "default", "w"), local(2, "bob", "mod", "w"),
                    local(3, "Amy", "default", "w"), local(4, "cat", "OWNER", "w"), local(5, "dan", "unknown", "w")), "main", config, true);
            assertEquals(List.of("cat", "bob", "Amy", "dan", "zed"), names(rows));
        }

        @Test void givenAnyInputOrder_whenArranged_thenTheResultIsTheSame() {
            List<TabEntry> entries = new ArrayList<>(List.of(local(1, "same", "", "w"), remote(2, "same", "", "lobby", "w"), local(3, "other", "", "w")));
            List<String> first = names(TabLayout.arrange(entries, "main", config(""), true));
            Collections.reverse(entries);
            assertEquals(first, names(TabLayout.arrange(entries, "main", config(""), true)));
            assertEquals(3, first.size());
        }

        @Test void givenRows_whenOrdered_thenOrderCountsDownFromTheTopAndIsUnique() {
            List<TabLayout.Row> rows = TabLayout.arrange(List.of(local(1, "a", "", "w"), local(2, "b", "", "w"), local(3, "c", "", "w")), "main", config(""), true);
            assertEquals(List.of(TabLayout.TOP, TabLayout.TOP - 1, TabLayout.TOP - 2), rows.stream().map(TabLayout.Row::order).toList());
        }

        @Test void givenGroupByServer_whenOnlyThisServerHasPlayers_thenNoHeaderRow() {
            List<TabLayout.Row> rows = TabLayout.arrange(List.of(local(1, "a", "", "w")), "main", config("group-by: [server]"), true);
            assertEquals(List.of("a"), names(rows));
        }

        @Test void givenGroupByServer_whenSeveralServers_thenThisServerFirstThenOthersByReadableName() {
            TabConfig config = config("group-by: [server]\nnetwork:\n  server-names: {zulu: Alpha, bravo: Bravo}\n");
            List<TabLayout.Row> rows = TabLayout.arrange(List.of(remote(1, "r1", "", "bravo", "w"), local(2, "me", "", "w"),
                    remote(3, "r3", "", "zulu", "w"), remote(4, "r4", "", "bravo", "w")), "main", config, true);
            assertEquals(List.of("#SERVER:main::1", "me", "#SERVER:zulu::1", "r3", "#SERVER:bravo::2", "r1", "r4"), names(rows),
                    "zulu is shown as Alpha, so it sorts before Bravo");
        }

        @Test void givenSectionsOff_whenGrouped_thenOnlyThePlayersAreListedInGroupOrder() {
            List<TabLayout.Row> rows = TabLayout.arrange(List.of(remote(1, "r", "", "lobby", "w"), local(2, "me", "", "w")), "main", config("group-by: [server]"), false);
            assertEquals(List.of("me", "r"), names(rows));
        }

        @Test void givenGroupByWorld_whenSeveralWorlds_thenWorldsInNameOrderWithHeaders() {
            List<TabLayout.Row> rows = TabLayout.arrange(List.of(local(1, "a", "", "world_nether"), local(2, "b", "", "world"), local(3, "c", "", "world_nether")),
                    "main", config("group-by: [world]"), true);
            assertEquals(List.of("#WORLD:main:world:1", "b", "#WORLD:main:world_nether:2", "a", "c"), names(rows));
        }

        @Test void givenServerAndWorld_whenGrouped_thenWorldsInsideEachServer() {
            List<TabLayout.Row> rows = TabLayout.arrange(List.of(local(1, "a", "", "w1"), remote(2, "b", "", "lobby", "hub"), remote(3, "c", "", "lobby", "arena")),
                    "main", config("group-by: [server, world]"), true);
            assertEquals(List.of("#SERVER:main::1", "#WORLD:main:w1:1", "a", "#SERVER:lobby::2", "#WORLD:lobby:arena:1", "c", "#WORLD:lobby:hub:1", "b"), names(rows));
        }

        @Test void givenHiddenServersAndWorlds_whenArranged_thenTheyAreLeftOut() {
            TabConfig config = config("hide-worlds: [secret]\nnetwork:\n  hide-servers: [Build]\n");
            List<TabLayout.Row> rows = TabLayout.arrange(List.of(local(1, "a", "", "secret"), local(2, "b", "", "w"), remote(3, "c", "", "build", "w"), remote(4, "d", "", "lobby", "w")),
                    "main", config, true);
            assertEquals(List.of("b", "d"), names(rows));
        }

        @Test void givenAPlayerOnAnotherServer_whenFakeIdsAreMade_thenTheyNeverEqualTheRealId() {
            UUID real = id(7);
            assertNotEquals(real, TabLayout.fakeId("lobby", real));
            assertEquals(TabLayout.fakeId("lobby", real), TabLayout.fakeId("LOBBY", real), "stable across restarts and case");
            assertNotEquals(TabLayout.fakeId("lobby", real), TabLayout.fakeId("arena", real));
        }

        @Test void givenOldClients_whenSortNamesAreMade_thenTheyAreShortAndSortLikeTheOrder() {
            String top = TabLayout.sortName(TabLayout.TOP), next = TabLayout.sortName(TabLayout.TOP - 1);
            assertTrue(top.length() <= 16 && top.compareTo(next) < 0);
        }
    }

    // ------------------------------------------------------------------ the roster of other servers

    @Nested class Roster {
        @Test void givenASnapshot_whenAnotherReplacesIt_thenPlayersWhoLeftAreGone() {
            TabRoster roster = new TabRoster();
            roster.apply("Lobby", List.of(remote(1, "a", "", "x", "w"), remote(2, "b", "", "x", "w")), 0, 100);
            assertEquals(2, roster.players().size());
            roster.apply("lobby", List.of(remote(2, "b", "", "x", "w")), 1, 100);
            assertEquals(List.of("b"), roster.players().stream().map(TabEntry::name).toList());
            assertEquals("lobby", roster.players().getFirst().server(), "tagged with the sender, not with what the payload claimed");
        }

        @Test void givenASilentServer_whenTheTimeoutPasses_thenItsPlayersAreRemovedAndTheOthersStay() {
            TabRoster roster = new TabRoster();
            roster.apply("a", List.of(remote(1, "p1", "", "", "w")), 0, 10);
            roster.apply("b", List.of(remote(2, "p2", "", "", "w")), 20_000, 10);
            assertEquals(1, roster.expire(31_000, 30_000));
            assertEquals(List.of("p2"), roster.players().stream().map(TabEntry::name).toList());
        }

        @Test void givenServersLeavingTheNetwork_whenRetained_thenTheirPlayersGo() {
            TabRoster roster = new TabRoster();
            roster.apply("a", List.of(remote(1, "p1", "", "", "w")), 0, 10);
            roster.apply("b", List.of(remote(2, "p2", "", "", "w")), 0, 10);
            assertEquals(1, roster.retain(Set.of("B", "main")));
            assertEquals(List.of("p2"), roster.players().stream().map(TabEntry::name).toList());
        }

        @Test void givenAnUnchangedSnapshot_whenAppliedAgain_thenNothingCountsAsChanged() {
            TabRoster roster = new TabRoster();
            roster.apply("a", List.of(remote(1, "p1", "", "", "w")), 0, 10);
            long before = roster.changes();
            roster.apply("a", List.of(remote(1, "p1", "", "", "w")), 5, 10);
            assertEquals(before, roster.changes());
        }

        @Test void givenMoreThanTheLimit_whenApplied_thenOnlyTheFirstOnesAreKept() {
            TabRoster roster = new TabRoster();
            List<TabEntry> many = new ArrayList<>();
            for (int i = 0; i < 20; i++) many.add(remote(i, "p" + i, "", "", "w"));
            roster.apply("a", many, 0, 5);
            assertEquals(5, roster.players().size());
        }
    }

    // ------------------------------------------------------------------ wire format

    @Nested class Wire {
        @Test void givenASnapshot_whenRoundTripped_thenEverythingSurvives() {
            TabEntry entry = new TabEntry(id(5), "Alice", "mod", "&c[Mod] ", " &7*", "", "world", 87, false);
            TabWire.Message message = TabWire.decode(TabWire.snapshot(List.of(entry)));
            assertEquals(TabWire.Type.SNAPSHOT, message.type());
            assertEquals(List.of(new TabEntry(id(5), "Alice", "mod", "&c[Mod] ", " &7*", "", "world", 87, true)), message.players());
        }

        @Test void givenSimpleMessages_whenDecoded_thenTheTypeIsKept() {
            assertEquals(TabWire.Type.BYE, TabWire.decode(TabWire.simple(TabWire.Type.BYE)).type());
            assertEquals(TabWire.Type.REQUEST, TabWire.decode(TabWire.simple(TabWire.Type.REQUEST)).type());
        }

        @Test void givenGarbage_whenDecoded_thenItIsDropped() {
            assertNull(TabWire.decode(null));
            assertNull(TabWire.decode(new byte[] {1}));
            assertNull(TabWire.decode(new byte[] {9, 0}));
            assertNull(TabWire.decode(new byte[] {1, 77}));
            assertNull(TabWire.decode(new byte[] {1, 0, 0, 5, 1, 2, 3}), "truncated snapshot");
        }

        @Test void givenHugeTexts_whenEncoded_thenTheyAreCutToTheLimit() {
            String huge = "x".repeat(5000);
            TabWire.Message message = TabWire.decode(TabWire.snapshot(List.of(new TabEntry(id(1), "n", "", huge, "", "", "w", 0, false))));
            assertEquals(TabWire.MAX_TEXT, message.players().getFirst().prefix().length());
        }

        @Test void givenMoreThanTheMaximum_whenEncoded_thenOnlyTheMaximumIsSent() {
            List<TabEntry> many = new ArrayList<>();
            for (int i = 0; i < TabWire.MAX_PLAYERS + 50; i++) many.add(local(i, "p" + i, "", "w"));
            assertEquals(TabWire.MAX_PLAYERS, TabWire.decode(TabWire.snapshot(many)).players().size());
        }
    }

    // ------------------------------------------------------------------ the exchange between servers

    static final class FakeLink implements TabNetwork.Link {
        boolean connected = true;
        String name = "main";
        Set<String> servers = new LinkedHashSet<>(List.of("main", "lobby"));
        final List<byte[]> sent = new ArrayList<>();
        BiConsumer<String, byte[]> listener;
        int subscriptions, closed;
        @Override public boolean connected() { return connected; }
        @Override public String serverName() { return name; }
        @Override public Collection<String> servers() { return servers; }
        @Override public int networkPlayers() { return 0; }
        @Override public void broadcast(byte[] payload) { sent.add(payload); }
        @Override public AutoCloseable subscribe(BiConsumer<String, byte[]> l) { listener = l; subscriptions++; return () -> closed++; }
        TabWire.Type lastType() { return TabWire.decode(sent.getLast()).type(); }
    }

    @Nested class Network {
        private final FakeLink link = new FakeLink();
        private final TabRoster roster = new TabRoster();
        private final TabNetwork network = new TabNetwork(link, roster);

        @Test void givenAnUnchangedList_whenPumped_thenItIsSentOnceAndAgainOnlyAfterTheRepublishTime() {
            network.start();
            List<TabEntry> mine = List.of(local(1, "me", "", "w"));
            network.pump(0, mine);
            int afterFirst = link.sent.size();
            network.pump(1000, mine);
            assertEquals(afterFirst, link.sent.size(), "nothing changed");
            network.pump(TabNetwork.REPUBLISH_MILLIS + 1, mine);
            assertEquals(afterFirst + 1, link.sent.size(), "a refresh so a restarted server learns us");
            assertEquals(TabWire.Type.SNAPSHOT, link.lastType());
        }

        @Test void givenAPlayerJoining_whenPumped_thenAFreshSnapshotGoesOutAtOnce() {
            network.start();
            network.pump(0, List.of(local(1, "me", "", "w")));
            int before = link.sent.size();
            network.pump(500, List.of(local(1, "me", "", "w"), local(2, "you", "", "w")));
            assertEquals(before + 1, link.sent.size());
            assertEquals(2, TabWire.decode(link.sent.getLast()).players().size());
        }

        @Test void givenNoOtherServer_whenPumped_thenNothingIsSent() {
            link.servers = new LinkedHashSet<>(List.of("main"));
            network.start();
            network.pump(0, List.of(local(1, "me", "", "w")));
            assertTrue(link.sent.stream().noneMatch(bytes -> TabWire.decode(bytes).type() == TabWire.Type.SNAPSHOT));
        }

        @Test void givenAnotherServersSnapshot_whenReceived_thenItsPlayersAreListedAndALaterSnapshotRemovesThemWhoLeft() {
            network.start();
            link.listener.accept("lobby", TabWire.snapshot(List.of(local(5, "a", "", "hub"), local(6, "b", "", "hub"))));
            assertEquals(2, roster.players().size());
            assertTrue(roster.players().stream().allMatch(entry -> entry.remote() && entry.server().equals("lobby")));
            link.listener.accept("lobby", TabWire.snapshot(List.of(local(6, "b", "", "hub"))));
            assertEquals(List.of("b"), roster.players().stream().map(TabEntry::name).toList());
        }

        @Test void givenGoodbye_whenReceived_thenThatServersPlayersAreRemoved() {
            network.start();
            link.listener.accept("lobby", TabWire.snapshot(List.of(local(5, "a", "", "hub"))));
            link.listener.accept("lobby", TabWire.simple(TabWire.Type.BYE));
            assertTrue(roster.isEmpty());
        }

        @Test void givenOurOwnOrBrokenMessages_whenReceived_thenTheyAreIgnored() {
            network.start();
            link.listener.accept("main", TabWire.snapshot(List.of(local(5, "a", "", "hub"))));
            link.listener.accept("lobby", new byte[] {1, 0, 0, 9});
            assertTrue(roster.isEmpty());
        }

        @Test void givenARequest_whenReceived_thenOurSnapshotFollowsAtOnce() {
            network.start();
            List<TabEntry> mine = List.of(local(1, "me", "", "w"));
            network.pump(0, mine);
            int before = link.sent.size();
            link.listener.accept("lobby", TabWire.simple(TabWire.Type.REQUEST));
            network.pump(100, mine);
            assertEquals(before + 1, link.sent.size());
        }

        @Test void givenAServerLeavingTheNetwork_whenPumped_thenItsPlayersAreRemoved() {
            network.start();
            network.pump(0, List.of());
            link.listener.accept("lobby", TabWire.snapshot(List.of(local(5, "a", "", "hub"))));
            link.servers = new LinkedHashSet<>(List.of("main"));
            assertTrue(network.pump(1000, List.of()), "reported as changed so the list is redrawn");
            assertTrue(roster.isEmpty());
        }

        @Test void givenASilentServer_whenTheTimeoutPasses_thenItsPlayersAreRemoved() {
            network.limits(30, 100);
            network.start();
            network.pump(0, List.of());
            link.listener.accept("lobby", TabWire.snapshot(List.of(local(5, "a", "", "hub"))));
            roster.touch("lobby", 0);
            network.pump(31_000, List.of());
            assertTrue(roster.isEmpty());
        }

        @Test void givenTheHubConnectionDrops_whenPumped_thenEveryRemotePlayerIsRemoved() {
            network.start();
            network.pump(0, List.of());
            link.listener.accept("lobby", TabWire.snapshot(List.of(local(5, "a", "", "hub"))));
            link.connected = false;
            network.pump(1000, List.of());
            assertTrue(roster.isEmpty());
        }

        @Test void givenTheHubReconnects_whenPumped_thenWeSubscribeAgainAskAndAnnounce() {
            network.start();
            link.connected = false;
            network.pump(0, List.of());
            link.connected = true;
            int before = link.sent.size();
            network.pump(1000, List.of(local(1, "me", "", "w")));
            assertEquals(2, link.subscriptions, "Core may have restarted its network");
            assertEquals(1, link.closed);
            assertEquals(TabWire.Type.REQUEST, TabWire.decode(link.sent.get(before)).type());
            assertEquals(TabWire.Type.SNAPSHOT, link.lastType());
        }

        @Test void givenStop_whenCalled_thenGoodbyeIsSentTheSubscriptionClosedAndTheRosterEmptied() {
            network.start();
            link.listener.accept("lobby", TabWire.snapshot(List.of(local(5, "a", "", "hub"))));
            network.stop();
            assertEquals(TabWire.Type.BYE, link.lastType());
            assertEquals(1, link.closed);
            assertTrue(roster.isEmpty());
        }
    }

    // ------------------------------------------------------------------ what is drawn

    private static TabPlan.Input input(List<TabEntry> local, List<TabEntry> remote, TabConfig config, boolean ordered, boolean sections, boolean fakes) {
        return new TabPlan.Input(local, remote, "main", config, config::serverLabel, true, sections, ordered, fakes);
    }

    @Nested class Plan {
        @Test void givenPrefixSuffixAndGroupColour_whenNamed_thenTheNameHasAllOfThem() {
            TabConfig config = config("group-colors:\n  admin: red\n");
            TabEntry admin = new TabEntry(id(1), "Eve", "admin", "&6[A] ", " &7*", "main", "w", 10, false);
            TabPlan.Plan plan = TabPlan.build(input(List.of(admin), List.of(), config, true, true, true));
            Component name = plan.locals().getFirst().name();
            assertEquals("[A] Eve *", plain(name));
            TextColor red = NamedTextColor.RED;
            assertTrue(has(name, part -> red.equals(part.color()) && plain(part).equals("Eve")) || has(name, part -> red.equals(part.color()) && plain(part).contains("Eve")),
                    "the group colour is applied to the name");
        }

        @Test void givenAPlayerOnAnotherServer_whenListed_thenTheEntryIsMarkedWithTheServerAndHasAFakeId() {
            TabConfig config = config("network:\n  server-names: {lobby: Lobby}\n");
            TabEntry other = remote(9, "Zoe", "", "lobby", "hub");
            TabPlan.Plan plan = TabPlan.build(input(List.of(), List.of(other), config, true, true, true));
            TabDiff.Fake fake = plan.fakes().getFirst();
            assertEquals("[Lobby] Zoe", plain(fake.display()));
            assertNotEquals(id(9), fake.id());
            assertEquals(TabLayout.fakeId("lobby", id(9)), fake.id());
        }

        @Test void givenTheSamePlayerLocalAndRemote_whenPlanned_thenOnlyTheRealOneIsListed() {
            TabPlan.Plan plan = TabPlan.build(input(List.of(local(9, "Zoe", "", "w")), List.of(remote(9, "Zoe", "", "lobby", "hub")), config(""), true, true, true));
            assertEquals(1, plan.locals().size());
            assertTrue(plan.fakes().isEmpty(), "a player who just switched here is never shown twice");
        }

        @Test void givenNoFakeEntries_whenPlanned_thenRemotePlayersAndHeadersAreLeftOut() {
            TabPlan.Plan plan = TabPlan.build(input(List.of(local(1, "me", "", "w")), List.of(remote(9, "Zoe", "", "lobby", "hub")), config("group-by: [server]"), true, true, false));
            assertTrue(plan.fakes().isEmpty());
            assertEquals(1, plan.locals().size());
        }

        @Test void givenOldServers_whenPlanned_thenRealPlayersKeepTheirOrderAndNoHeaderRowsAppear() {
            TabPlan.Plan plan = TabPlan.build(input(List.of(local(1, "me", "", "w")), List.of(remote(9, "Zoe", "", "lobby", "hub")), config("group-by: [server]"), false, true, true));
            assertEquals(-1, plan.locals().getFirst().order(), "no numeric order without 1.21.2");
            assertEquals(1, plan.fakes().size(), "only the remote player, no header row");
            assertTrue(plan.fakes().getFirst().sortName().startsWith("~") && plan.fakes().getFirst().sortName().length() <= 16);
        }

        @Test void givenNewServers_whenPlanned_thenSectionRowsHaveTextCountAndOrderAboveTheirPlayers() {
            TabPlan.Plan plan = TabPlan.build(input(List.of(local(1, "me", "", "w")), List.of(remote(9, "Zoe", "", "lobby", "hub")), config("group-by: [server]"), true, true, true));
            Map<String, TabDiff.Fake> byText = new HashMap<>();
            for (TabDiff.Fake fake : plan.fakes()) byText.put(plain(fake.display()), fake);
            assertEquals(3, plan.fakes().size(), "two header rows and the remote player: " + byText.keySet());
            assertTrue(byText.containsKey("» main (1)") && byText.containsKey("» lobby (1)"), byText.keySet().toString());
            assertTrue(byText.get("» main (1)").order() > plan.locals().getFirst().order());
            assertTrue(byText.get("» lobby (1)").order() > byText.get("[lobby] Zoe").order());
            assertTrue(plan.locals().getFirst().order() > byText.get("» lobby (1)").order(), "this server's section comes first");
        }

        @Test void givenNamesSwitchedOff_whenPlanned_thenRealNamesAreLeftAlone() {
            TabPlan.Input in = new TabPlan.Input(List.of(local(1, "me", "", "w")), List.of(), "main", config(""), key -> key, false, true, true, true);
            assertNull(TabPlan.build(in).locals().getFirst().name());
        }
    }

    // ------------------------------------------------------------------ the entry lifecycle

    static final class RecordingEntries implements FakeEntries {
        final Map<UUID, Map<UUID, TabDiff.Fake>> clients = new HashMap<>();
        boolean fail;
        int packets;
        Map<UUID, TabDiff.Fake> of(Player viewer) { return clients.computeIfAbsent(viewer.getUniqueId(), key -> new HashMap<>()); }
        @Override public boolean available() { return true; }
        @Override public boolean ordered() { return true; }
        @Override public boolean add(Player viewer, Collection<TabDiff.Fake> fakes) {
            if (fail) return false;
            packets++;
            for (var fake : fakes) of(viewer).put(fake.id(), fake);
            return true;
        }
        @Override public boolean update(Player viewer, Collection<TabDiff.Fake> fakes) {
            if (fail) return false;
            packets++;
            for (var fake : fakes) assertTrue(of(viewer).containsKey(fake.id()), "update of an unknown entry");
            for (var fake : fakes) of(viewer).put(fake.id(), fake);
            return true;
        }
        @Override public boolean remove(Player viewer, Collection<UUID> removed) {
            if (fail) return false;
            packets++;
            for (UUID id : removed) assertNotNull(of(viewer).remove(id), "removal of an unknown entry");
            return true;
        }
    }

    private static Player viewer(int n) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id(1000 + n));
        return player;
    }

    private static TabDiff.Fake fake(int n, String text, int order, int ping) { return new TabDiff.Fake(id(n), "~" + n, Component.text(text), order, ping); }

    @Nested class Lifecycle {
        private final RecordingEntries entries = new RecordingEntries();
        private final TabSync sync = new TabSync(entries);
        private final Player viewer = viewer(1);

        @Test void givenAPlayerJoiningThenLeavingAnotherServer_whenSynced_thenTheEntryAppearsChangesAndDisappears() {
            sync.apply(viewer, List.of(fake(1, "Zoe", 10, 20)));
            assertEquals(Set.of(id(1)), entries.of(viewer).keySet());
            sync.apply(viewer, List.of(fake(1, "Zoe*", 10, 20)));
            assertEquals("Zoe*", plain(entries.of(viewer).get(id(1)).display()));
            sync.apply(viewer, List.of());
            assertTrue(entries.of(viewer).isEmpty());
        }

        @Test void givenNothingChanged_whenSyncedAgain_thenNoPacketIsSent() {
            sync.apply(viewer, List.of(fake(1, "Zoe", 10, 20)));
            int packets = entries.packets;
            assertFalse(sync.apply(viewer, List.of(fake(1, "Zoe", 10, 20))));
            assertEquals(packets, entries.packets);
        }

        @Test void givenASmallLatencyChange_whenSynced_thenNoPacketButABiggerStepIsSent() {
            sync.apply(viewer, List.of(fake(1, "Zoe", 10, 20)));
            assertFalse(sync.apply(viewer, List.of(fake(1, "Zoe", 10, 90))));
            assertTrue(sync.apply(viewer, List.of(fake(1, "Zoe", 10, 400))));
            assertEquals(400, entries.of(viewer).get(id(1)).ping());
        }

        @Test void givenAReorder_whenSynced_thenEntriesAreUpdatedNotRecreated() {
            sync.apply(viewer, List.of(fake(1, "a", 10, 0), fake(2, "b", 9, 0)));
            sync.apply(viewer, List.of(fake(1, "a", 9, 0), fake(2, "b", 10, 0)));
            assertEquals(9, entries.of(viewer).get(id(1)).order());
            assertEquals(10, entries.of(viewer).get(id(2)).order());
        }

        @Test void givenAChangedProfileName_whenSynced_thenTheEntryIsRemovedAndAddedAgain() {
            sync.apply(viewer, List.of(fake(1, "a", 10, 0)));
            sync.apply(viewer, List.of(new TabDiff.Fake(id(1), "~new", Component.text("a"), 10, 0)));
            assertEquals("~new", entries.of(viewer).get(id(1)).sortName());
        }

        @Test void givenAFailingSend_whenSyncedAgain_thenItIsRetriedAndNothingIsAssumedShown() {
            entries.fail = true;
            sync.apply(viewer, List.of(fake(1, "a", 10, 0)));
            assertTrue(sync.shown(viewer.getUniqueId()).isEmpty());
            entries.fail = false;
            sync.apply(viewer, List.of(fake(1, "a", 10, 0)));
            assertEquals(Set.of(id(1)), entries.of(viewer).keySet());
        }

        @Test void givenAViewerReconnecting_whenForgotten_thenTheNextSyncSendsEverythingAgain() {
            sync.apply(viewer, List.of(fake(1, "a", 10, 0)));
            entries.clients.clear();            // the client lost its list
            sync.forget(viewer.getUniqueId());
            sync.apply(viewer, List.of(fake(1, "a", 10, 0)));
            assertEquals(Set.of(id(1)), entries.of(viewer).keySet());
        }

        @Test void givenSeveralViewers_whenSynced_thenEachHasItsOwnState() {
            Player other = viewer(2);
            sync.apply(viewer, List.of(fake(1, "a", 10, 0)));
            sync.apply(other, List.of(fake(1, "a", 10, 0), fake(2, "b", 9, 0)));
            sync.apply(viewer, List.of());
            assertTrue(entries.of(viewer).isEmpty());
            assertEquals(2, entries.of(other).size());
        }

        @Test void givenTheModuleStopping_whenCleared_thenTheViewerHasNoFakeEntriesLeft() {
            sync.apply(viewer, List.of(fake(1, "a", 10, 0), fake(2, "b", 9, 0)));
            sync.clear(viewer);
            assertTrue(entries.of(viewer).isEmpty());
            assertTrue(sync.shown(viewer.getUniqueId()).isEmpty());
        }

        @Test void givenAServerGoingDownMidSession_whenRosterAndSyncRun_thenItsPlayersVanishFromEveryViewer() {
            FakeLink link = new FakeLink();
            TabRoster roster = new TabRoster();
            TabNetwork network = new TabNetwork(link, roster);
            network.start();
            link.listener.accept("lobby", TabWire.snapshot(List.of(local(5, "a", "", "hub"), local(6, "b", "", "hub"))));
            TabConfig config = config("group-by: [server]");
            Supplier<List<TabDiff.Fake>> draw = () -> TabPlan.build(input(List.of(local(1, "me", "", "w")), roster.players(), config, true, true, true)).fakes();
            sync.apply(viewer, draw.get());
            assertEquals(4, entries.of(viewer).size(), "two headers and two players");
            link.listener.accept("lobby", TabWire.simple(TabWire.Type.BYE));
            sync.apply(viewer, draw.get());
            assertTrue(entries.of(viewer).isEmpty(), "headers go with the last player of a server");
        }
    }

    // ------------------------------------------------------------------ config and switches

    @Nested class Switches {
        @Test void givenNothingConfigured_whenParsed_thenDefaultsAreSane() {
            TabConfig defaults = TabConfig.defaults();
            assertEquals(List.of(TabConfig.Sort.RANK, TabConfig.Sort.NAME), defaults.sort());
            assertEquals(20, defaults.updateTicks());
            assertFalse(defaults.groupServers() || defaults.groupWorlds());
        }

        @Test void givenBadValues_whenParsed_thenTheyAreClampedOrIgnored() {
            TabConfig config = config("update-ticks: 1\nsort: [nonsense, ping, ping]\nnetwork:\n  timeout-seconds: 99999\n  max-players-per-server: 0\n");
            assertEquals(10, config.updateTicks());
            assertEquals(List.of(TabConfig.Sort.PING), config.sort());
            assertEquals(600, config.ttlSeconds());
            assertEquals(1, config.maxPerServer());
        }

        @Test void givenAnOldConfigWithoutTheSection_whenRead_thenTheModuleAndItsNetworkPartAreOff() {
            Settings old = new Settings(YamlConfiguration.loadConfiguration(new File("src/test/resources/config-1.16.yml")), Logger.getLogger("test"));
            assertTrue(old.enabled(Settings.Feature.TABLIST), "a missing key counts as on");
            assertFalse(old.active(Settings.Feature.TABLIST_NETWORK));
            assertTrue(old.active(Settings.Feature.TABLIST_HEADER));
            YamlConfiguration explicitOff = new YamlConfiguration();
            explicitOff.set("tablist.enabled", false);
            Settings kept = new Settings(explicitOff, Logger.getLogger("test"));
            assertFalse(kept.active(Settings.Feature.TABLIST), "an explicit false is kept");
            assertFalse(kept.active(Settings.Feature.TABLIST_HEADER), "needs the module switch");
        }

        @Test void givenTheShippedConfig_whenRead_thenTheModuleShipsOnAndTheSwitchesDependOnIt() {
            YamlConfiguration shipped = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
            assertTrue(shipped.getBoolean("tablist.enabled", false));
            assertFalse(shipped.getBoolean("tablist.network.enabled", true));
            assertTrue(new Settings(shipped, Logger.getLogger("test")).active(Settings.Feature.TABLIST));
            YamlConfiguration on = new YamlConfiguration();
            for (String key : shipped.getKeys(true)) if (!shipped.isConfigurationSection(key)) on.set(key, shipped.get(key));
            on.set("tablist.enabled", true);
            Settings enabled = new Settings(on, Logger.getLogger("test"));
            assertTrue(enabled.active(Settings.Feature.TABLIST_HEADER) && enabled.active(Settings.Feature.TABLIST_NAMES) && enabled.active(Settings.Feature.TABLIST_SECTIONS));
            assertFalse(enabled.active(Settings.Feature.TABLIST_NETWORK), "the network part needs its own switch");
            on.set(Settings.Feature.CHAT.path, false);
            assertFalse(new Settings(on, Logger.getLogger("test")).active(Settings.Feature.TABLIST), "everything is off while chat is off");
        }

        @Test void givenEveryLanguage_whenRead_thenTheDefaultTextsExistAndTheirPlaceholdersAreKnown() {
            for (String code : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
                YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
                for (String key : List.of("tablist.header", "tablist.footer", "tablist.network-line")) {
                    String text = lang.getString(key, "");
                    assertFalse(text.isBlank(), code + " " + key);
                    for (var matcher = java.util.regex.Pattern.compile("\\{([a-z_]+)}").matcher(text); matcher.find(); )
                        assertTrue(Set.of("server", "network_online", "world", "tps", "ping", "count", "players").contains(matcher.group(1)), code + " " + key + " " + matcher.group());
                }
            }
        }

        @Test void givenTheLanguageTemplates_whenConverted_thenBracesBecomeTags() {
            String text = TabList.tags(YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/en.yml")).getString("tablist.footer"));
            assertFalse(text.contains("{"));
            assertTrue(text.contains("<tps>") && text.contains("<ping>") && text.contains("<world>"));
        }
    }

    @Nested class Texts {
        @Test void givenAPrefixFromAnotherServer_whenParsed_thenColoursWorkButClicksDoNot() {
            Component hostile = TabText.safe("<click:run_command:'/op me'><red>[X] </red></click>");
            assertFalse(has(hostile, part -> part.clickEvent() != null), "no click event survives");
            assertEquals("[X] ", plain(TabText.safe("&c[X] ")));
            assertEquals("[X] ", plain(TabText.safe("§c[X] ")));
            assertTrue(has(TabText.safe("<red>x</red>"), part -> NamedTextColor.RED.equals(part.color())));
            assertEquals("Hi", plain(TabText.safe("Hi")));
        }

        @Test void givenTpsAndPing_whenColoured_thenTheyFollowTheirThresholds() {
            assertEquals(NamedTextColor.GREEN, TabText.tps(19.9).color());
            assertEquals(NamedTextColor.YELLOW, TabText.tps(16).color());
            assertEquals(NamedTextColor.RED, TabText.tps(5).color());
            assertEquals("20.0", plain(TabText.tps(25)));
            assertEquals("-", plain(TabText.tps(Double.NaN)));
            assertEquals(NamedTextColor.RED, TabText.ping(400).color());
        }
    }
}
