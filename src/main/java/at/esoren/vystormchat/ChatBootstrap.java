package at.esoren.vystormchat;

import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.plugin.java.JavaPlugin;

/** Bukkit loads this entry point before we know whether Core is available. */
public final class ChatBootstrap extends JavaPlugin {
    static final String MIN_CORE = "0.65.0";
    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?(?:[-+].+)?");
    private Object delegate;
    private Runnable stopFull;

    /** Returns the Core-backed implementation, or null in Lite mode or after shutdown. */
    public Object fullPlugin() {
        return delegate;
    }

    @Override public void onEnable() {
        var manager = getServer().getPluginManager();
        var core = manager.getPlugin("vystorm_core");
        if (core != null && core.isEnabled() && supports(core.getDescription().getVersion())) {
            var full = new ChatPlugin(this);
            delegate = full;
            stopFull = full::onDisable;
            full.onEnable();
        } else {
            manager.registerEvents(new LiteMode(), this);
            getLogger().info(LiteMode.NOTICE);
        }
    }

    static boolean supports(String version) {
        var installed = VERSION.matcher(version);
        if (!installed.matches()) return false;
        String[] minimum = MIN_CORE.split("\\.");
        for (int i = 0; i < minimum.length; i++) {
            var part = new java.math.BigInteger(Objects.requireNonNullElse(installed.group(i + 1), "0"));
            int comparison = part.compareTo(new java.math.BigInteger(minimum[i]));
            if (comparison != 0) return comparison > 0;
        }
        return true;
    }

    @Override public void onDisable() {
        delegate = null;
        if (stopFull != null) {
            stopFull.run();
            stopFull = null;
        }
    }
}
