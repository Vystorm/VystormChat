package at.esoren.vystormchat;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;

final class LiteMode implements Listener {
    static final String NOTICE = "Running in Lite mode. Install Vystorm Core for menus, settings and more: "
            + "https://www.spigotmc.org/resources/vystorm-core.139848/";
    private static final String STAFF = "vystormchat.channel.staff";

    @EventHandler public void join(PlayerJoinEvent event) {
        if (event.getPlayer().isOp()) event.getPlayer().sendMessage(NOTICE);
    }

    @EventHandler(ignoreCancelled = true) public void chat(AsyncPlayerChatEvent event) {
        String message = event.getMessage();
        boolean staff = message.startsWith("#");
        if (staff && !event.getPlayer().hasPermission(STAFF)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage("You do not have permission to use staff chat.");
            return;
        }
        if (staff || message.startsWith("!")) {
            message = message.substring(1).stripLeading();
            if (message.isBlank()) {
                event.setCancelled(true);
                return;
            }
        }
        if (staff) {
            // Public chat bridges observe uncancelled messages regardless of the Bukkit recipients.
            event.setCancelled(true);
            String line = "[Staff] " + event.getPlayer().getName() + ": " + message;
            for (var player : event.getRecipients()) {
                if (player.hasPermission(STAFF)) player.sendMessage(line);
            }
            return;
        }
        event.setMessage(message);
        event.setFormat("[G] %1$s: %2$s");
    }
}
