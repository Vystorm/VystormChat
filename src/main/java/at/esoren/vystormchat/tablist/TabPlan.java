package at.esoren.vystormchat.tablist;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.kyori.adventure.text.Component;

/**
 * Turns who is where into what the tab list should show: a name and order for every local player, and the fake
 * entries (players of other servers, section headers). Pure, no server calls.
 * May be used on any thread.
 */
final class TabPlan {
    /** What to set on a real player: {@code name} null = leave the name alone, {@code order} negative = leave the order alone. */
    record Local(UUID id, Component name, int order) {}

    /**
     * @param names      set list names of real players
     * @param sections   draw section headers (needs fake entries and list order)
     * @param ordered    the server sends the numeric list order
     * @param fakesAvailable fake entries work, so players of other servers and headers can be shown
     */
    record Input(List<TabEntry> local, List<TabEntry> remote, String localServer, TabConfig config, Function<String, String> label,
                 boolean names, boolean sections, boolean ordered, boolean fakesAvailable) {}

    record Plan(List<Local> locals, List<TabDiff.Fake> fakes, List<TabLayout.Row> rows) {}

    private TabPlan() {}

    static Plan build(Input in) {
        TabConfig config = in.config();
        Set<UUID> here = new HashSet<>();
        List<TabEntry> all = new ArrayList<>();
        for (TabEntry entry : in.local()) {
            here.add(entry.id());
            all.add(entry.onServer(in.localServer()));
        }
        if (in.fakesAvailable()) for (TabEntry entry : in.remote()) if (!here.contains(entry.id())) all.add(entry);
        List<TabLayout.Row> rows = TabLayout.arrange(all, in.localServer(), config, in.sections() && in.ordered() && in.fakesAvailable());
        List<Local> locals = new ArrayList<>();
        List<TabDiff.Fake> fakes = new ArrayList<>();
        for (TabLayout.Row row : rows) {
            switch (row.kind()) {
                case PLAYER -> {
                    TabEntry entry = row.entry();
                    if (!entry.remote()) {
                        Component name = in.names() ? TabText.name(config.nameFormat(), entry, config, in.label().apply(entry.server())) : null;
                        locals.add(new Local(entry.id(), name, in.ordered() ? row.order() : -1));
                    } else {
                        fakes.add(new TabDiff.Fake(row.fakeId(), sortName(in.ordered(), row),
                                TabText.name(config.remoteFormat(), entry, config, in.label().apply(entry.server())), row.order(), entry.ping()));
                    }
                }
                case SERVER, WORLD -> fakes.add(new TabDiff.Fake(row.fakeId(), sortName(in.ordered(), row),
                        TabText.section(row, config, in.label().apply(row.server())), row.order(), 0));
            }
        }
        return new Plan(locals, fakes, rows);
    }

    /** With list order the profile name only breaks ties, so it stays stable; without it the name carries the position. */
    private static String sortName(boolean ordered, TabLayout.Row row) {
        return ordered ? "~" + row.fakeId().toString().substring(0, 8) : TabLayout.sortName(row.order());
    }
}
