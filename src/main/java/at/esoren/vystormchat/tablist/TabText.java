package at.esoren.vystormchat.tablist;

import at.esoren.vystormchat.format.Formats;

import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.format.TextDecoration;

/** Texts of the tab list: names, section headers and the coloured numbers of the header and footer. May be used on any thread. */
final class TabText {
    /** Colours, decorations, gradients: what a prefix from another server may use. Never clicks, hovers or fonts. */
    private static final MiniMessage STYLE_ONLY = MiniMessage.builder().strict(false).tags(TagResolver.resolver(
            StandardTags.color(), StandardTags.decorations(TextDecoration.BOLD), StandardTags.decorations(TextDecoration.ITALIC),
            StandardTags.decorations(TextDecoration.UNDERLINED), StandardTags.decorations(TextDecoration.STRIKETHROUGH),
            StandardTags.gradient(), StandardTags.rainbow(), StandardTags.reset())).build();
    private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.builder().character('§').hexColors().build();
    private static final LegacyComponentSerializer AMPERSAND = LegacyComponentSerializer.builder().character('&').hexColors().build();

    private TabText() {}

    /** A prefix or suffix in any usual form, restricted to styling (it may come from another server). */
    static Component safe(String text) {
        if (text == null || text.isEmpty()) return Component.empty();
        if (text.indexOf('§') >= 0) return SECTION.deserialize(text);
        if (text.indexOf('&') >= 0 && text.matches("(?s).*&[0-9a-fk-orA-FK-OR#].*")) return AMPERSAND.deserialize(text);
        if (text.indexOf('<') >= 0) {
            try { return STYLE_ONLY.deserialize(text); } catch (RuntimeException notMini) { return Component.text(text); }
        }
        return Component.text(text);
    }

    /** The tags every name format may use. */
    static TagResolver playerTags(TabEntry entry, TabConfig config, String serverLabel) {
        TextColor color = Formats.color(config.groupColors().get(entry.group().toLowerCase(Locale.ROOT)));
        return TagResolver.resolver(
                Placeholder.unparsed("player", entry.name()),
                Placeholder.component("prefix", safe(entry.prefix())),
                Placeholder.component("suffix", safe(entry.suffix())),
                Placeholder.unparsed("group", entry.group()),
                color == null ? Placeholder.styling("group_color") : Placeholder.styling("group_color", color),
                Placeholder.unparsed("world", entry.world()),
                Placeholder.unparsed("server", serverLabel),
                Placeholder.unparsed("ping", Integer.toString(entry.ping())));
    }

    static Component name(String format, TabEntry entry, TabConfig config, String serverLabel) {
        return Formats.render(format, null, playerTags(entry, config, serverLabel));
    }

    static Component section(TabLayout.Row row, TabConfig config, String serverLabel) {
        String format = row.kind() == TabLayout.Kind.SERVER ? config.sectionServer() : config.sectionWorld();
        return Formats.render(format, null,
                Placeholder.unparsed("server", serverLabel), Placeholder.unparsed("world", row.world()),
                Placeholder.unparsed("count", Integer.toString(row.count())));
    }

    /** Ticks per second, one decimal, green from 19, yellow from 15, else red; a dash when the server cannot tell. */
    static Component tps(double tps) {
        if (Double.isNaN(tps)) return Component.text("-", NamedTextColor.GRAY);
        double shown = Math.min(20.0, Math.max(0, tps));
        return Component.text(String.format(Locale.ROOT, "%.1f", shown), shown >= 19 ? NamedTextColor.GREEN : shown >= 15 ? NamedTextColor.YELLOW : NamedTextColor.RED);
    }

    /** Latency in milliseconds, green below 100, yellow below 250, else red. */
    static Component ping(int ping) {
        return Component.text(Integer.toString(ping), ping < 100 ? NamedTextColor.GREEN : ping < 250 ? NamedTextColor.YELLOW : NamedTextColor.RED);
    }
}
