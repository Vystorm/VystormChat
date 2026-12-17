package at.esoren.vystormchat.bubbles;

import at.esoren.vystormchat.ChatPlugin;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.region.AreaFlag;
import org.bukkit.entity.Player;

/** Checks whether the player may display speech bubbles. Server thread only for Bukkit operations. Snapshot reads may run on any thread. Internal, not API. */
public interface ChatFlags {
    String SPEECH_BUBBLES = "speech-bubbles";
    ChatFlags NONE = writer -> true;

    boolean allowsSpeechBubbles(Player writer);

    static ChatFlags register(ChatPlugin plugin) {
        return CoreApi.has(CoreApi.Capability.AREA_FLAGS) ? Core.register(plugin) : NONE;
    }

    // Loaded only when Core provides the area-flags capability.
    final class Core {
        private Core() {}

        static ChatFlags register(ChatPlugin plugin) {
            String label = "area-flag." + SPEECH_BUBBLES;
            AreaFlag flag = plugin.core().area().flags().register(plugin.owner(), SPEECH_BUBBLES, AreaFlag.Kind.PLAYER,
                    plugin.lang().ref(label), plugin.lang().ref(label + "-desc"));
            return writer -> flag.allowed(writer, writer.getLocation());
        }
    }
}
