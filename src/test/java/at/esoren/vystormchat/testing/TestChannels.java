package at.esoren.vystormchat.testing;

import at.esoren.vystormchat.chat.Channel;

import java.util.Map;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/** Builds channels from YAML text, the same way the plugin reads config.yml. Runs on any thread with isolated fixtures. Internal, not API. */
public final class TestChannels {
    private TestChannels() {}

    /** Internal, not API. */
    public static Map<String, Channel> parse(String yaml) {
        YamlConfiguration config = new YamlConfiguration();
        try { config.loadFromString(yaml); } catch (InvalidConfigurationException broken) { throw new IllegalArgumentException(broken); }
        return Channel.parseAll(config.getConfigurationSection("channels"), null);
    }

    /** Internal, not API. */
    public static Channel one(String body) {
        return parse("channels:\n  test:\n" + body.indent(4)).get("test");
    }
}
