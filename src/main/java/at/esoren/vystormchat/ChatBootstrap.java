package at.esoren.vystormchat;

import Vystorm.vystorm_core.CoreApi;
import org.bukkit.plugin.java.JavaPlugin;

/** The plugin.yml main class: checks the Vystorm Core version, then starts {@link ChatPlugin}. Server thread only. */
public final class ChatBootstrap extends JavaPlugin {
    static final String MIN_CORE = "0.88.0";
    private Object delegate;
    private Runnable stop;

    /** Returns the running implementation for optional integrations, or null before start and after shutdown. */
    public Object fullPlugin() {
        return delegate;
    }

    @Override public void onEnable() {
        if (!CoreApi.atLeast(MIN_CORE)) {
            getLogger().severe("Vystorm Core " + MIN_CORE + " or newer is required; please update Core first.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        ChatPlugin full = new ChatPlugin(this);
        delegate = full;
        stop = full::onDisable;
        full.onEnable();
    }

    @Override public void onDisable() {
        delegate = null;
        if (stop != null) stop.run();
        stop = null;
    }
}
