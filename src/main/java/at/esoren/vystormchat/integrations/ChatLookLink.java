package at.esoren.vystormchat.integrations;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.chat.ChatLook;
import java.util.function.Consumer;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Core's Vystorm chat look (Core 0.83.0, capability {@code chat-look}) behind one switch, {@code chat-look.enabled}
 * (on): the chat box and input field as a Vystorm panel (Core's pack), a channel colour bar in front of every channel
 * line and the tab line as chips, both only for players whose client has the pack and who keep the personal setting on.
 * Every call is safe on an older Core: then {@link #shows} is false and nothing changes.
 * Server thread only for Bukkit operations. Snapshot reads may run on any thread.
 * Internal, not API.
 */
public final class ChatLookLink {
    /** Chip states (mirrors Core's ChatLook.Chip, so this class loads on an older Core). Internal, not API. */
    public enum Chip { NORMAL, SELECTED, UNREAD, MENTION }

    /** Seam for tests: the look per player, the bar and the chip. */
    interface Look {
        boolean shows(Player player);
        Component bar(TextColor colour);
        Component chip(Component label, int labelWidth, Chip state);
        Component space(int px);
    }

    static final Look CORE = new Look() {
        @Override public boolean shows(Player player) { return ChatLook.shows(player); }
        @Override public Component bar(TextColor colour) { return ChatLook.bar(colour); }
        @Override public Component chip(Component label, int labelWidth, Chip state) { return ChatLook.chip(label, labelWidth, ChatLook.Chip.valueOf(state.name())); }
        @Override public Component space(int px) { return ChatLook.space(px); }
    };

    private volatile Look look;

    /** Internal, not API. */
    public ChatLookLink() { this(null); }

    ChatLookLink(Look look) { this.look = look; }

    /** Turns the look on or off (enable and reload). {@code changed}: a player switched the personal setting. Internal, not API. */
    public void configure(Plugin owner, boolean wanted, Consumer<Player> changed, Logger log) {
        look = null;
        boolean available;
        try { available = CoreApi.has(CoreApi.Capability.CHAT_LOOK); } catch (LinkageError tooOld) { available = false; }
        if (!available) return;
        try {
            if (!wanted) { ChatLook.disable(owner); return; }
            if (ChatLook.enable(owner, changed)) look = CORE;
        } catch (RuntimeException | LinkageError failed) {
            log.warning("Vystorm chat look not available: " + failed);
        }
    }

    /** Whether this player gets bars and chips. Internal, not API. */
    public boolean shows(Player player) {
        Look current = look;
        if (current == null || player == null) return false;
        try { return current.shows(player); } catch (RuntimeException | LinkageError failed) { return false; }
    }

    /** {@code line} with the bar in {@code colour} in front, when the player gets the look. Internal, not API. */
    public Component withBar(Player viewer, TextColor colour, Component line) {
        if (colour == null || !shows(viewer)) return line;
        try { return Component.text().append(look.bar(colour)).append(line).build(); }
        catch (RuntimeException | LinkageError failed) { return line; }
    }

    /** Space in the look font; null when the look is off. Internal, not API. */
    public Component space(int px) {
        Look current = look;
        if (current == null) return null;
        try { return current.space(px); } catch (RuntimeException | LinkageError failed) { return null; }
    }

    /** {@code line} with the bar in front (the caller checked {@link #shows}); the plain line when the look is off. Internal, not API. */
    public Component withBarAlways(TextColor colour, Component line) {
        Look current = look;
        if (current == null || colour == null) return line;
        try { return Component.text().append(current.bar(colour)).append(line).build(); }
        catch (RuntimeException | LinkageError failed) { return line; }
    }

    /** A chip around {@code label}; null when the look is off (the caller draws the plain tab). Internal, not API. */
    public Component chip(Component label, int labelWidth, Chip state) {
        Look current = look;
        if (current == null) return null;
        try { return current.chip(label, labelWidth, state); } catch (RuntimeException | LinkageError failed) { return null; }
    }
}
