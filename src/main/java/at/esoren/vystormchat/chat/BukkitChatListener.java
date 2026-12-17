package at.esoren.vystormchat.chat;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.moderation.storage.MuteStore;
import at.esoren.vystormchat.tabs.ChatTabs;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;

/** Bukkit chat adapter; the Paper renderer remains in its separately loaded adapter. Server thread only for Bukkit operations. Snapshot reads may run on any thread. Internal, not API. */
public final class BukkitChatListener implements Listener {
    private final ChatPlugin plugin;
    private final Map<AsyncPlayerChatEvent, Delivery> pending = new ConcurrentHashMap<>();
    /** Internal, not API. */
    public BukkitChatListener(ChatPlugin plugin) { this.plugin = plugin; }

    @EventHandler(priority = EventPriority.LOWEST)
    public void muted(AsyncPlayerChatEvent event) {
        if (plugin.recoveryRequired()) { event.setCancelled(true); plugin.lang().send(event.getPlayer(), "chat-failed"); return; }
        long now = System.currentTimeMillis();
        MuteStore.Mute mute = plugin.mutes().active(event.getPlayer(), now);
        if (mute == null) return;
        event.setCancelled(true);
        ChatService.Denied denied = plugin.service().muted(mute, now);
        plugin.lang().send(event.getPlayer(), denied.key(), denied.placeholders());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void chat(AsyncPlayerChatEvent event) {
        if (plugin.off(Settings.Feature.CHAT)) return; // chat.enabled off: the server chat stays as it is
        try {
            String raw = event.getMessage();
            Player player = event.getPlayer();
            Settings settings = plugin.service().settings();
            ChatTabs tabs = plugin.tabs();
            if (tabs != null && tabs.routePrivate(player, raw)) { event.setCancelled(true); return; } // a private tab is selected
            Channel.Prefixed route = Channel.route(settings, raw, () -> plugin.focus(player));
            Channel channel = route.channel();
            String text = route.text();
            ChatService.Outcome outcome = plugin.service().prepare(player, channel, text, ChatService.Source.CHAT, new ArrayList<>(event.getRecipients()));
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
                        event.setCancelled(true);
                        event.getRecipients().clear();
                        plugin.tasks().now(() -> plugin.service().deliver(delivery));
                        pending.remove(event);
                    } else {
                        // Keep public events available to configured chat relays. Bukkit cannot render
                        // per viewer, so real player delivery is performed once after final cancellation checks.
                        event.getRecipients().removeIf(viewer -> !delivery.reach.containsKey(viewer.getUniqueId()) || delivery.tabHidden.contains(viewer.getUniqueId()));
                        event.setMessage(delivery.plain);
                        event.setFormat(settings.consoleLog ? plugin.core().compat().platform().legacy(delivery.render(Bukkit.getConsoleSender())).replace("%", "%%") : "");
                    }
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            event.setCancelled(true);
            event.getRecipients().clear();
            Delivery failed = pending.remove(event);
            if (failed != null) failed.failed.run();
            plugin.getLogger().log(Level.WARNING, "Bukkit chat pipeline failed; message was not delivered", failure);
            plugin.core().compat().platform().sendMessage(event.getPlayer(), Component.text(event.getMessage()));
            plugin.lang().send(event.getPlayer(), "chat-failed");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void finished(AsyncPlayerChatEvent event) {
        Delivery delivery = pending.remove(event);
        if (delivery == null) return;
        if (event.isCancelled()) { delivery.failed.run(); return; }
        Delivery accepted = takeRecipients(event, delivery);
        plugin.tasks().now(() -> {
            // A later MONITOR listener can still cancel before this main-thread task runs.
            if (event.isCancelled()) { accepted.failed.run(); return; }
            plugin.service().deliver(accepted, false);
        });
    }

    static Delivery takeRecipients(AsyncPlayerChatEvent event, Delivery delivery) {
        var recipients = new java.util.HashSet<java.util.UUID>();
        for (Player viewer : event.getRecipients()) recipients.add(viewer.getUniqueId());
        // Suppress native string delivery after all ordinary recipient filters have run.
        event.getRecipients().clear();
        return delivery.restrictTo(recipients);
    }
}
