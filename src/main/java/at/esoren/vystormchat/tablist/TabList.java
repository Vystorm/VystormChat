package at.esoren.vystormchat.tablist;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.format.Formats;
import at.esoren.vystormchat.profile.PlayerState;
import at.esoren.vystormchat.profile.States;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.MetadataValue;

/**
 * The tab list (player list): header and footer with placeholders, names with prefix, suffix and group colour, order
 * by rank, sections per server and per world, and players of the other servers of the network as fake entries.
 * Switches: tablist.enabled (the module, on by default since 1.27.0), .header, .names, .network, .sections. Server thread.
 *
 * <p>Paper-only calls (adventure list names, header and footer) fall back to legacy text on Spigot; the numeric list
 * order (Minecraft 1.21.2+) is reached by reflection, so the plugin still compiles and runs on 1.20.6.
 * Server thread only.
 * Internal, not API.
 */
public final class TabList implements Listener {
    private final ChatPlugin plugin;
    private final TabNetwork network;
    private final TabRoster roster = new TabRoster();
    private final Supplier<FakeEntries> fakeSource;
    private final Method orderSetter;

    private FakeEntries fakes = FakeEntries.NONE;
    private TabSync sync = new TabSync(FakeEntries.NONE);
    private volatile TabConfig config = TabConfig.defaults();
    private boolean active, dirty, loggedFallback;
    private long cycle;
    // Folia: written from each viewer's own thread
    private final Map<UUID, Component> listNames = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Integer> orders = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, List<Component>> headerFooter = new java.util.concurrent.ConcurrentHashMap<>();

    /** Internal, not API. */
    public TabList(ChatPlugin plugin, TabNetwork.Link link, Supplier<FakeEntries> fakeSource) {
        this.plugin = plugin;
        this.network = new TabNetwork(link, roster);
        this.fakeSource = fakeSource;
        Method setter = null;
        try { setter = Player.class.getMethod("setPlayerListOrder", int.class); } catch (ReflectiveOperationException | LinkageError none) { /* older server */ }
        this.orderSetter = setter;
    }

    /** Internal, not API. */
    public void configure(ConfigurationSection section) {
        config = TabConfig.parse(section);
        network.limits(config.ttlSeconds(), config.maxPerServer());
        dirty = true;
    }

    private boolean on(Settings.Feature feature) {
        ChatService service = plugin.service();
        return service != null && service.settings().active(feature);
    }

    /** Whether the module is running (the switch is on and chat is on). */
    boolean running() { return active; }

    // ------------------------------------------------------------------ cycle

    /** Every 10 ticks on the server thread. Internal, not API. */
    public void tick() {
        if (!on(Settings.Feature.TABLIST)) {
            if (active) teardown();
            return;
        }
        if (!active) activate();
        boolean networkOn = on(Settings.Feature.TABLIST_NETWORK);
        if (networkOn) {
            network.start();
            if (network.pump(System.currentTimeMillis(), publishable())) dirty = true;
        } else if (!roster.isEmpty()) {
            network.stop();
            dirty = true;
        }
        int every = Math.max(1, config.updateTicks() / 10);
        if (++cycle % every != 0 && !dirty) return;
        dirty = false;
        try { render(); }
        catch (RuntimeException | LinkageError failure) { plugin.getLogger().log(java.util.logging.Level.WARNING, "Tab list update failed", failure); }
    }

    private void activate() {
        active = true;
        FakeEntries source = fakeSource == null ? FakeEntries.NONE : fakeSource.get();
        fakes = source == null ? FakeEntries.NONE : source;
        sync = new TabSync(fakes);
        listNames.clear();
        orders.clear();
        headerFooter.clear();
        dirty = true;
    }

    /** Hands every viewer the plain list back: no fake entries, own names and order, empty header and footer. */
    void teardown() {
        if (!active) return;
        active = false;
        network.stop();
        for (Player player : Bukkit.getOnlinePlayers()) {
            sync.clear(player);
            if (listNames.containsKey(player.getUniqueId())) listName(player, null);
            if (orders.containsKey(player.getUniqueId())) order(player, 0);
            if (headerFooter.containsKey(player.getUniqueId())) headerFooter(player, Component.empty(), Component.empty());
        }
        listNames.clear();
        orders.clear();
        headerFooter.clear();
    }

    /** Internal, not API. */
    public void stop() { teardown(); }

    // ------------------------------------------------------------------ drawing

    private String localServer() {
        String name = network.serverName();
        if (name != null && !name.isEmpty()) return name;
        return config.serverName().isEmpty() ? Bukkit.getServer().getName() : config.serverName();
    }

    private String label(String id) {
        TabConfig now = config;
        if (id.equalsIgnoreCase(localServer()) && !now.serverName().isEmpty() && !now.serverNames().containsKey(id.toLowerCase(Locale.ROOT))) return now.serverName();
        return now.serverLabel(id);
    }

    private static boolean vanished(Player player) {
        try { for (MetadataValue value : player.getMetadata("vanished")) if (value.asBoolean()) return true; }
        catch (RuntimeException none) { /* no metadata */ }
        return false;
    }

    private static int ping(Player player) {
        try { return player.getPing(); } catch (RuntimeException | LinkageError unsupported) { return 0; }
    }

    /** Local players as {@link TabEntry} (server left empty; the plan fills it in). */
    private List<TabEntry> locals(boolean hideVanished) {
        List<TabEntry> out = new ArrayList<>();
        States states = plugin.states();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (hideVanished && vanished(player)) continue;
            PlayerState state = states == null ? null : states.get(player.getUniqueId());
            out.add(new TabEntry(player.getUniqueId(), player.getName(), state == null ? "" : state.group(), state == null ? "" : state.prefix(),
                    state == null ? "" : state.suffix(), "", player.getWorld().getName(), ping(player), false));
        }
        return out;
    }

    /** What other servers may learn about our players: not the vanished, ping in steps of 25 ms. */
    private List<TabEntry> publishable() {
        List<TabEntry> out = new ArrayList<>();
        for (TabEntry entry : locals(true)) out.add(new TabEntry(entry.id(), entry.name(), entry.group(), entry.prefix(), entry.suffix(), "", entry.world(), entry.ping() / 25 * 25, false));
        return out;
    }

    private void render() {
        TabConfig now = config;
        boolean names = on(Settings.Feature.TABLIST_NAMES), header = on(Settings.Feature.TABLIST_HEADER);
        boolean networkOn = on(Settings.Feature.TABLIST_NETWORK), sections = on(Settings.Feature.TABLIST_SECTIONS);
        boolean usable = fakes.available() && (networkOn || sections);
        boolean ordered = fakes.ordered() && orderSetter != null;
        TabPlan.Plan plan = TabPlan.build(new TabPlan.Input(locals(false), networkOn ? roster.players() : List.of(), localServer(), now,
                this::label, names, sections, ordered, usable));
        if (networkOn && !fakes.available() && !loggedFallback) {
            loggedFallback = true;
            plugin.getLogger().info("Tab list: this server cannot add entries to the player list; other servers are listed in the footer instead.");
        }
        Map<UUID, Player> online = new HashMap<>();
        for (Player player : Bukkit.getOnlinePlayers()) online.put(player.getUniqueId(), player);
        // Folia: the plan is made here; each player's list entry and view are sent on his own thread
        var tasks = plugin.tasks();
        for (TabPlan.Local mark : plan.locals()) {
            Player player = online.get(mark.id());
            if (player == null) continue;
            tasks.runFor(player, () -> {
                if (mark.name() != null && !mark.name().equals(listNames.get(mark.id()))) { listName(player, mark.name()); listNames.put(mark.id(), mark.name()); }
                if (mark.order() >= 0 && !Integer.valueOf(mark.order()).equals(orders.get(mark.id()))) { order(player, mark.order()); orders.put(mark.id(), mark.order()); }
            });
        }
        if (!names) restoreNames(online);
        TabSync currentSync = sync;
        for (Player viewer : online.values()) tasks.runFor(viewer, () -> {
            if (usable) currentSync.apply(viewer, plan.fakes());
            else currentSync.clear(viewer);
            if (header) drawHeader(viewer, now, plan);
            else if (headerFooter.remove(viewer.getUniqueId()) != null) headerFooter(viewer, Component.empty(), Component.empty());
        });
    }

    private void restoreNames(Map<UUID, Player> online) {
        for (UUID id : List.copyOf(listNames.keySet())) {
            Player player = online.get(id);
            listNames.remove(id);
            if (player != null) plugin.tasks().runFor(player, () -> listName(player, null));
        }
    }

    private void drawHeader(Player viewer, TabConfig now, TabPlan.Plan plan) {
        String language = plugin.lang().language(viewer);
        Component top = template(viewer, language, now.header(), "tablist.header", now, plan, false);
        Component bottom = template(viewer, language, now.footer(), "tablist.footer", now, plan, true);
        List<Component> pair = List.of(top, bottom);
        if (pair.equals(headerFooter.get(viewer.getUniqueId()))) return;
        headerFooter.put(viewer.getUniqueId(), pair);
        headerFooter(viewer, top, bottom);
    }

    private Component template(Player viewer, String language, List<String> lines, String key, TabConfig now, TabPlan.Plan plan, boolean footer) {
        String text = lines.isEmpty() ? tags(plugin.lang().raw(language, key)) : String.join("\n", lines);
        Settings settings = plugin.service().settings();
        Function<String, String> papi = settings.placeholderApi && plugin.hooks().papi() ? token -> plugin.hooks().placeholder(viewer, token) : null;
        int local = Bukkit.getOnlinePlayers().size();
        int remote = roster.players().size();
        boolean listed = on(Settings.Feature.TABLIST_NETWORK) && !fakes.available();
        int everyone = network.connected() ? Math.max(network.networkPlayers(), local + remote) : local;
        Component networkList = networkList(language, now);
        Component result = Formats.render(text, papi, settings::trustedPlaceholder,
                Placeholder.unparsed("server", label(localServer())),
                Placeholder.unparsed("online", Integer.toString(local)),
                Placeholder.unparsed("max", Integer.toString(Bukkit.getMaxPlayers())),
                Placeholder.unparsed("network_online", Integer.toString(everyone)),
                Placeholder.unparsed("servers", Integer.toString(1 + network.others().size())),
                Placeholder.unparsed("world", viewer.getWorld().getName()),
                Placeholder.unparsed("world_online", Integer.toString(viewer.getWorld().getPlayers().size())),
                Placeholder.unparsed("player", viewer.getName()),
                Placeholder.component("ping", TabText.ping(ping(viewer))),
                Placeholder.component("tps", TabText.tps(tps())),
                Placeholder.component("network_list", networkList));
        if (footer && listed && !text.contains("<network_list>") && remote > 0) result = result.append(Component.newline()).append(networkList);
        return result;
    }

    /** One line per other server with players: the footer's stand-in for fake entries. */
    private Component networkList(String language, TabConfig now) {
        Map<String, List<String>> byServer = TabLayout.namesByServer(roster.players());
        List<Component> lines = new ArrayList<>();
        String line = tags(plugin.lang().raw(language, "tablist.network-line"));
        for (var server : byServer.entrySet()) {
            List<String> names = server.getValue();
            String shown = String.join(", ", names.subList(0, Math.min(names.size(), 8))) + (names.size() > 8 ? " +" + (names.size() - 8) : "");
            lines.add(Formats.render(line, null, Placeholder.unparsed("server", now.serverLabel(server.getKey())),
                    Placeholder.unparsed("count", Integer.toString(names.size())), Placeholder.unparsed("players", shown)));
        }
        return Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), lines);
    }

    /** The language files write placeholders as {name}; the format engine reads them as <name>. */
    static String tags(String text) { return text.replaceAll("\\{([a-z_]+)}", "<$1>"); }

    private static double tps() {
        try { return Bukkit.getTPS()[0]; } catch (RuntimeException | LinkageError unsupported) { return Double.NaN; }
    }

    // ------------------------------------------------------------------ Paper-only calls with a Spigot fallback

    private void listName(Player player, Component name) {
        try { player.playerListName(name); }
        catch (LinkageError spigot) { player.setPlayerListName(name == null ? null : plugin.core().compat().platform().legacy(name)); }
    }

    private void order(Player player, int order) {
        if (orderSetter == null) return;
        try { orderSetter.invoke(player, order); } catch (ReflectiveOperationException | RuntimeException unsupported) { /* stays in name order */ }
    }

    private void headerFooter(Player player, Component header, Component footer) {
        try { player.sendPlayerListHeaderAndFooter(header, footer); }
        catch (LinkageError spigot) {
            var platform = plugin.core().compat().platform();
            player.setPlayerListHeaderFooter(platform.legacy(header), platform.legacy(footer));
        }
    }

    // ------------------------------------------------------------------ events

    @EventHandler public void join(PlayerJoinEvent event) {
        sync.forget(event.getPlayer().getUniqueId());
        headerFooter.remove(event.getPlayer().getUniqueId());
        dirty = true;
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        sync.forget(id);
        listNames.remove(id);
        orders.remove(id);
        headerFooter.remove(id);
        dirty = true;
    }

    @EventHandler public void world(PlayerChangedWorldEvent event) { dirty = true; }
}
