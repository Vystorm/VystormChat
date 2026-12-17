package at.esoren.vystormchat.rankings;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.moderation.storage.MuteStore;
import at.esoren.vystormchat.profile.PlayerState;
import at.esoren.vystormchat.profile.Profile;
import at.esoren.vystormchat.rankings.storage.MessageCounts;

import Vystorm.vystorm_core.CoreApi;

/** Registers snapshot placeholders and gates optional rankings on the server thread only. Internal, not API. */
public final class RankingRegistration {
    // ---- ranking chat:messages (1.19.0, Core 0.67.0) ----

    /** Core capability of rankings as placeholders (Core 0.67.0). */
    static final String RANKINGS_CAPABILITY = "placeholder-rankings";
    /** Set once the placeholders are registered at start; loads before that do not offer the ranking yet. */
    private boolean rankingsReady, rankingsRefused;
    private final ChatPlugin runtime;

    /** Internal, not API. */
    public RankingRegistration(ChatPlugin runtime) { this.runtime = runtime; }

    /** Internal, not API. */
    public void ready() {
        rankingsReady = true;
        applyRankings();
    }

    /** Offers or removes the ranking after the settings were read; nothing at all on a Core older than 0.67.0. Internal, not API. */
    public void applyRankings() {
        if (!rankingsReady) return;
        if (runtime.core() == null) return;
        Throwable refused = rankings(CoreApi.has(RANKINGS_CAPABILITY), runtime.owner(), runtime.core()::placeholders,
                runtime.service().settings().enabled(Settings.Feature.RANKINGS), () -> runtime.messageCounts(), key -> runtime.lang() == null ? key : runtime.lang().ref(key));
        if (refused != null && !rankingsRefused) {
            rankingsRefused = true;
            runtime.getLogger().warning("Rankings not offered: " + refused);
        }
    }

    /**
     * Declares (or removes) the ranking when Core has rankings. The class naming Core's ranking types is only loaded
     * inside this check. Returns the refusal (logged once by the caller), null when it worked or there was nothing to do.
     */
    static Throwable rankings(boolean coreHasRankings, org.bukkit.plugin.Plugin plugin,
                              java.util.function.Supplier<Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface> registry,
                              boolean on, java.util.function.Supplier<MessageCounts> counts, java.util.function.UnaryOperator<String> ref) {
        if (!coreHasRankings) return null;
        try {
            ChatRankings.apply(plugin, registry.get(), on, counts, ref);
            return null;
        } catch (RuntimeException | LinkageError refused) {
            return refused;
        }
    }

    /** The namespace {@code chat}; every value reads the immutable snapshots of the chat thread, so all are async-safe. Internal, not API. */
    public void registerPlaceholders(Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface registry) {
        ChatPlaceholders.register(registry, runtime.owner(), new ChatPlaceholders.Source() {
            @Override public Settings settings() { return runtime.service() == null ? null : runtime.service().settings(); }
            @Override public Profile profile(java.util.UUID player) { return runtime.profiles() == null ? null : runtime.profiles().cached(player); }
            @Override public PlayerState state(java.util.UUID player) { return runtime.states() == null ? null : runtime.states().get(player); }
            @Override public MuteStore.Mute mute(java.util.UUID player, long now) { return runtime.mutes() == null ? null : runtime.mutes().active(player, now); }
            @Override public java.util.UUID partner(java.util.UUID player) { return runtime.messages() == null ? null : runtime.messages().partner(player); }
        }, key -> runtime.lang() == null ? key : runtime.lang().ref(key));
    }
}
