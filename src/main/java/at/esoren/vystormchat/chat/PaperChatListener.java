package at.esoren.vystormchat.chat;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.moderation.storage.MuteStore;
import at.esoren.vystormchat.tabs.ChatTabs;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Level;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** Paper event adapter, loaded only when its event API exists. Server thread only for Bukkit operations. Snapshot reads may run on any thread. */
final class PaperChatListener implements Listener {
    private final ChatPlugin plugin;
    private final java.util.Map<AsyncChatEvent, Delivery> pending = new java.util.concurrent.ConcurrentHashMap<>();
    /** The renderer set on each delivered message, to see whether another plugin replaced it. */
    private final java.util.Map<AsyncChatEvent, Object> renderers = new java.util.concurrent.ConcurrentHashMap<>();

    void observeAcceptance() {
        plugin.core().priority().stages().handle(plugin.owner(), AsyncChatEvent.class,
                Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE, true, this::finished);
    }

    public void finished(AsyncChatEvent event) {
        Delivery delivery = pending.remove(event);
        Object ours = renderers.remove(event);
        if (delivery == null) return;
        Object now = event.renderer();
        if (ours != null && now != null && !event.isCancelled() && now != ours && !plugin.off(Settings.Feature.COMPATIBILITY_CHECK))
            plugin.conflicts().rendererReplaced(ChatConflicts.pluginOf(now.getClass()));
        if (event.isCancelled()) { delivery.failed.run(); return; }
        var recipients = new java.util.HashSet<java.util.UUID>();
        for (Audience viewer : event.viewers()) if (viewer instanceof Player player) recipients.add(player.getUniqueId());
        if (event.viewers().isEmpty()) delivery.failed.run();
        else plugin.service().after(delivery.restrictTo(recipients));
    }

    PaperChatListener(ChatPlugin plugin) { this.plugin = plugin; }
    /** Mutes first, before party chat toggles and other chat plugins get the message. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChatMuted(AsyncChatEvent event) {
        if (plugin.recoveryRequired()) { event.setCancelled(true); plugin.lang().send(event.getPlayer(), "chat-failed"); return; }
        if (plugin.off(Settings.Feature.CHAT)) return; // chat.enabled off: the server chat stays as it is
        long now = System.currentTimeMillis();
        MuteStore.Mute mute = plugin.mutes().active(event.getPlayer(), now);
        if (mute == null) return;
        event.setCancelled(true);
        ChatService.Denied denied = plugin.service().muted(mute, now);
        plugin.lang().send(event.getPlayer(), denied.key(), denied.placeholders());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (plugin.off(Settings.Feature.CHAT)) return;
        Player player = event.getPlayer();
        failClosed(event, () -> handle(event), failure -> {
            Delivery failed = pending.remove(event);
            renderers.remove(event);
            if (failed != null) failed.failed.run();
            // never fall back to the server chat: a staff or party message would reach everyone
            plugin.getLogger().log(Level.WARNING, "Chat pipeline failed for " + player.getName() + "; the message was not sent", failure);
            plugin.core().compat().platform().sendMessage(player, event.originalMessage().colorIfAbsent(NamedTextColor.GRAY));
            plugin.lang().send(player, "chat-failed");
        });
    }

    /**
     * Runs {@code handling}; when it fails, the event is cancelled and its viewers cleared, so the message never goes
     * out through the server chat with the wrong (all) recipients.
     */
    static void failClosed(AsyncChatEvent event, Runnable handling, Consumer<Throwable> failed) {
        try {
            handling.run();
        } catch (RuntimeException | LinkageError failure) {
            event.setCancelled(true);
            try { event.viewers().clear(); } catch (RuntimeException unmodifiable) { /* cancelled is enough */ }
            failed.accept(failure);
        }
    }

    private void handle(AsyncChatEvent event) {
        Player player = event.getPlayer();
        Settings settings = plugin.service().settings();
        String raw = PlainTextComponentSerializer.plainText().serialize(event.message());
        ChatTabs tabs = plugin.tabs();
        if (tabs != null && tabs.routePrivate(player, raw)) { event.setCancelled(true); return; } // a private tab is selected
        Channel.Prefixed route = Channel.route(settings, raw, () -> plugin.focus(player));
        Channel channel = route.channel();
        String text = route.text();
        List<Player> candidates = new ArrayList<>();
        for (Audience viewer : event.viewers()) if (viewer instanceof Player other) candidates.add(other);
        ChatService.Outcome outcome = plugin.service().prepare(player, channel, text, ChatService.Source.CHAT, candidates);
        switch (outcome) {
            case ChatService.Denied denied -> {
                event.setCancelled(true);
                plugin.lang().send(player, denied.key(), denied.placeholders());
                if (channel == null || !channel.writable(player::hasPermission))
                    plugin.core().compat().platform().sendMessage(player, net.kyori.adventure.text.Component.text(raw)
                            .clickEvent(net.kyori.adventure.text.event.ClickEvent.suggestCommand(raw)));
            }
            case ChatService.Ignored ignored -> event.setCancelled(true);
            case ChatService.Forward forward -> {
                event.setCancelled(true);
                // Folia: the player's command runs on his own thread; when he left first the message counts as failed
                plugin.tasks().entityLater(player, -1, () -> plugin.service().forwarded(player, forward), forward.failed());
            }
            case ChatService.Deliver deliver -> {
                Delivery delivery = deliver.delivery();
                pending.put(event, delivery);
                if (!settings.relayed(delivery.channel)) {
                    // out of the server chat, so DiscordSRV and other chat listeners never see staff/party/... messages
                    event.setCancelled(true);
                    plugin.tasks().now(() -> plugin.service().deliver(delivery));
                    pending.remove(event);
                    return;
                }
                boolean console = settings.consoleLog;
                event.viewers().removeIf(viewer -> viewer instanceof Player other
                        ? !delivery.reach.containsKey(other.getUniqueId()) || delivery.tabHidden.contains(other.getUniqueId()) : !console);
                event.message(delivery.body("en", null));
                io.papermc.paper.chat.ChatRenderer renderer = (source, displayName, message, viewer) -> delivery.render(viewer);
        renderers.put(event, renderer);
        event.renderer(renderer);
            }
        }
    }

}
