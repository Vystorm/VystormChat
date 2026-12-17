package at.esoren.vystormchat.chat;

import at.esoren.vystormchat.ChatPlugin;

import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Level;
import org.bukkit.entity.Player;

/** Waits for queued work from any thread outside the target player's region. Internal, not API. */
public final class PlayerCall {
    private PlayerCall() {}

    /** Internal, not API. */
    public static <T> T await(ChatPlugin plugin, Player player, Supplier<T> work, T fallback) {
        try {
            var started = new java.util.concurrent.atomic.AtomicBoolean();
            Future<T> future = plugin.callFor(player, () -> started.compareAndSet(false, true) ? work.get() : fallback);
            try { return future.get(3, TimeUnit.SECONDS); }
            catch (java.util.concurrent.TimeoutException | InterruptedException stopped) {
                boolean interrupted = stopped instanceof InterruptedException;
                try {
                    if (started.compareAndSet(false, true)) { future.cancel(false); return fallback; }
                    // Once the operation started (possibly a debit), report its actual result.
                    while (true) {
                        try { return future.get(); }
                        catch (InterruptedException again) { interrupted = true; }
                    }
                } finally { if (interrupted) Thread.currentThread().interrupt(); }
            }
        } catch (Exception failed) {
            plugin.getLogger().log(Level.FINE, "Server thread did not answer in time", failed);
            return fallback;
        }
    }
}
