package at.esoren.vystormchat.ui;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Shared, pure presentation for the chat screens. Services supply localized snapshots, never live inventories. Server thread only for Bukkit operations. Snapshot reads may run on any thread. */
final class ChatPanel {
    static final int PAGE_SIZE = 8;
    /** FORM: one text field (its label in {@code value}) and a submit button ({@code label}); the text is the value. */
    enum Kind { BUTTON, TOGGLE, NUMBER, FORM }
    record Control(String id, String label, Material icon, String target, Kind kind, Object value,
                   boolean handover, String confirmation) {}
    record Field(String label, Object value) {}
    record Row(String id, String title, String subtitle, Ui.Icon icon, List<Field> fields, List<Control> controls) {}
    record Data(String title, String subtitle, Material icon, boolean collection, List<Row> rows,
                List<Field> fields, List<Control> controls, List<Control> footer, boolean tabs,
                List<Control> choices, String chosen) {
        Data(String title, String subtitle, Material icon, boolean collection, List<Row> rows,
             List<Field> fields, List<Control> controls, List<Control> footer, boolean tabs) {
            this(title, subtitle, icon, collection, rows, fields, controls, footer, tabs, List.of(), "");
        }
    }
    interface Actions {
        boolean allowed(Player player);
        Result run(Player player, String action, String target, Object value);
    }

    // One instance per screen; selection and page survive refreshes, but are removed on logout.
    private final PlatformCompatInterface platform;
    private final Map<UUID, String> selected = new HashMap<>();
    private final Map<UUID, Integer> pages = new HashMap<>();
    private final Map<UUID, String> tabs = new HashMap<>();

    ChatPanel(PlatformCompatInterface platform) { this.platform = platform; }

    void forget(UUID player) {
        selected.remove(player);
        pages.remove(player);
        tabs.remove(player);
    }
    void page(UUID player, int page) { pages.put(player, Math.max(0, page)); }
    void select(UUID player, String key) { selected.put(player, key); }

    Panel render(PanelContext ctx, Data data, Actions actions) {
        UUID player = ctx.player().getUniqueId();
        int count = Math.max(1, (data.rows().size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.clamp(pages.getOrDefault(player, 0), 0, count - 1);
        List<Row> visible = data.rows().subList(page * PAGE_SIZE, Math.min(data.rows().size(), (page + 1) * PAGE_SIZE));
        Row chosen = visible.stream().filter(r -> r.id().equals(selected.get(player))).findFirst()
                .orElse(visible.isEmpty() ? null : visible.getFirst());
        Ui.Box content = Ui.col().gap(8);
        if (!data.fields().isEmpty()) content.child(fields(data.fields()).id("summary"));
        if (data.collection()) {
            Ui.ListView list = Ui.list("entries").empty(ctx.text("panel.empty")).grow(2)
                    .items(visible, r -> Ui.listItem(r.id(), r.title()).subtitle(r.subtitle()).icon(r.icon()))
                    .selected(chosen == null ? null : chosen.id())
                    .onSelect((a, id) -> {
                        if (!actions.allowed(a.player())) return Result.error(ctx.text("no-permission"));
                        if (visible.stream().noneMatch(r -> r.id().equals(id))) return Result.error(ctx.text("panel.stale"));
                        select(a.player().getUniqueId(), id);
                        a.refresh();
                        return Result.ok();
                    });
            Ui.Box detail = Ui.col().gap(6).grow(3);
            if (chosen != null) {
                if (chosen.icon() instanceof Ui.ItemIcon icon) detail.child(icon.id("detail-item").size(32));
                detail.child(Ui.heading(chosen.title()).level(2).id("detail-title"));
                if (!chosen.subtitle().isBlank()) detail.child(Ui.badge(chosen.subtitle()).id("detail-state"));
                if (!chosen.fields().isEmpty()) detail.child(fields(chosen.fields()).id("detail-fields"));
                addControls(detail, chosen.controls(), ctx, actions);
            }
            content.child(Ui.row().gap(8).children(list, detail));
            if (count > 1) content.child(Ui.text(ctx.text("panel.page", "page", page + 1, "pages", count)).id("page"));
        }
        Ui.Box controls = Ui.col().gap(6);
        addControls(controls, data.controls(), ctx, actions);
        Panel panel = Panel.page(data.title()).icon(Ui.item(data.icon()))
                .size(data.collection() ? Panel.Size.LARGE : Panel.Size.MEDIUM);
        if (!data.subtitle().isBlank()) panel.subtitle(data.subtitle());
        if (data.tabs()) {
            panel.child(Ui.tabs("chat-tabs").tab("channels", ctx.text("panel.channels"), content)
                    .tab("personal", ctx.text("panel.personal"), controls)
                    .lazyTab("hub", ctx.text("chat-hub"))
                    .select(tabs.getOrDefault(player, "channels"))
                    .onTab((a, id) -> {
                        if (!actions.allowed(a.player())) return Result.error(ctx.text("no-permission"));
                        if ("hub".equals(id)) {
                            a.closeAndThen(p -> actions.run(p, "hub", "", null));
                            return Result.ok();
                        }
                        if (!List.of("channels", "personal").contains(id)) return Result.error(ctx.text("panel.stale"));
                        tabs.put(a.player().getUniqueId(), id);
                        a.refresh();
                        return Result.ok();
                    }));
        } else if (!data.choices().isEmpty()) {
            // one real tab per choice (history channels); the open one carries the content, the others are built on demand
            var bar = Ui.tabs("choice-tabs");
            String open = "";
            for (Control choice : data.choices()) {
                if (choice.target().equals(data.chosen())) {
                    open = choice.id();
                    bar.tab(choice.id(), choice.label(), Ui.col().gap(8).children(content, controls));
                } else bar.lazyTab(choice.id(), choice.label());
            }
            panel.child(bar.select(open).onTab((a, id) -> {
                if (!actions.allowed(a.player())) return Result.error(ctx.text("no-permission"));
                Control pick = data.choices().stream().filter(c -> c.id().equals(id)).findFirst().orElse(null);
                if (pick == null) return Result.error(ctx.text("panel.stale"));
                Result result = actions.run(a.player(), pick.id(), pick.target(), null);
                a.refresh();
                return result;
            }));
        } else panel.children(content, controls);
        List<Ui.Button> footer = new ArrayList<>();
        if (count > 1) {
            footer.add(pageButton(ctx, actions, "previous", page - 1, page == 0));
            footer.add(pageButton(ctx, actions, "next", page + 1, page == count - 1));
        }
        for (Control control : data.footer()) footer.add(button(control, ctx, actions).ghost());
        return panel.footer(footer.toArray(Ui.Button[]::new));
    }

    private Ui.Button pageButton(PanelContext ctx, Actions actions, String id, int page, boolean disabled) {
        return Ui.button(id).label(ctx.text("reports." + id)).icon(Ui.item(Material.ARROW)).ghost().disabled(disabled)
                .onClick(a -> {
                    if (!actions.allowed(a.player())) return Result.error(ctx.text("no-permission"));
                    pages.put(a.player().getUniqueId(), Math.max(0, page));
                    selected.remove(a.player().getUniqueId());
                    a.refresh();
                    return Result.ok();
                });
    }

    private static Ui.Kv fields(List<Field> fields) {
        Ui.Kv kv = Ui.kv();
        for (Field field : fields) kv.row(field.label(), field.value());
        return kv;
    }

    /** Adds the controls in order; only the first plain button (the main action) is drawn as primary. */
    private void addControls(Ui.Box box, List<Control> list, PanelContext ctx, Actions actions) {
        boolean primary = true;
        for (Control control : list) {
            if (control.kind() == Kind.BUTTON && control.confirmation() == null && primary) {
                box.child(button(control, ctx, actions).primary());
                primary = false;
            } else box.child(control(control, ctx, actions));
        }
    }

    private Ui.Element<?> control(Control c, PanelContext ctx, Actions actions) {
        return switch (c.kind()) {
            case BUTTON -> button(c, ctx, actions);
            case TOGGLE -> Ui.toggle(c.id(), c.label()).value(Boolean.TRUE.equals(c.value()))
                    .onChange((a, value) -> run(a, c, value, ctx, actions));
            case NUMBER -> Ui.number(c.id(), c.label()).range(0, 3600, 1).decimals(0).value(((Number) c.value()).doubleValue())
                    .onChange((a, value) -> run(a, c, value, ctx, actions));
            case FORM -> Ui.form(c.id(), c.label()).child(Ui.input(c.id() + "-text", c.value()).maxLength(256))
                    .onSubmit((a, values) -> run(a, c, values.get(c.id() + "-text") instanceof String text ? text : "", ctx, actions));
        };
    }

    private Ui.Button button(Control c, PanelContext ctx, Actions actions) {
        Ui.Button button = Ui.button(c.id()).label(c.label()).icon(Ui.item(c.icon()))
                .onClick(a -> run(a, c, null, ctx, actions));
        if (c.confirmation() != null) button.danger().confirm(c.label(), c.confirmation());
        return button;
    }

    private Result run(PanelAction a, Control c, Object value, PanelContext ctx, Actions actions) {
        if (!actions.allowed(a.player())) return Result.error(ctx.text("no-permission"));
        if (c.handover()) {
            // The dispatcher checks permission and current state again after the delayed handover.
            a.closeAndThen(p -> {
                Result result = actions.run(p, c.id(), c.target(), value);
                if (!result.success()) platform.sendMessage(p, result.message());
            });
            return Result.ok();
        }
        Result result = actions.run(a.player(), c.id(), c.target(), value);
        a.refresh();
        return result;
    }
}
