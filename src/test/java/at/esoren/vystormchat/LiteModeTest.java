package at.esoren.vystormchat;

import java.util.HashSet;
import java.util.Set;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiteModeTest {
    private static Listener start(String version) throws Exception {
        var descriptor = YamlConfiguration.loadConfiguration(new java.io.File("src/main/resources/plugin.yml"));
        var type = Class.forName(descriptor.getString("main")).asSubclass(JavaPlugin.class);
        var plugin = mock(type, CALLS_REAL_METHODS);
        var manager = mock(PluginManager.class);
        var server = mock(Server.class);
        var logger = mock(Logger.class);
        doReturn(logger).when(plugin).getLogger();
        doReturn(server).when(plugin).getServer();
        when(server.getPluginManager()).thenReturn(manager);
        if (version != null) {
            var core = mock(Plugin.class);
            when(core.isEnabled()).thenReturn(true);
            when(core.getDescription()).thenReturn(new PluginDescriptionFile("vystorm_core", version, "example.Core"));
            when(manager.getPlugin("vystorm_core")).thenReturn(core);
        }
        plugin.onEnable();
        var listener = ArgumentCaptor.forClass(Listener.class);
        verify(manager).registerEvents(listener.capture(), same(plugin));
        verify(logger).info(LiteMode.NOTICE);
        plugin.onDisable();
        return listener.getValue();
    }

    @Test void startsWithoutCoreAndWithOldCore() throws Exception {
        if (Boolean.getBoolean("chat.test.noCore"))
            assertThrows(ClassNotFoundException.class, () -> Class.forName("Vystorm.vystorm_core.API"));
        assertInstanceOf(LiteMode.class, start(null));
        assertInstanceOf(LiteMode.class, start("0.9.9"));
        assertTrue(ChatBootstrap.supports("0.65.0"));
        assertTrue(ChatBootstrap.supports("0.79.0-SNAPSHOT"));
        assertFalse(ChatBootstrap.supports("unknown"));
    }

    @Test void onlyOperatorsReceiveJoinNotice() throws Exception {
        var lite = (LiteMode) start(null);
        var join = mock(PlayerJoinEvent.class);
        var player = mock(Player.class);
        when(join.getPlayer()).thenReturn(player);
        lite.join(join);
        verify(player, never()).sendMessage(anyString());
        when(player.isOp()).thenReturn(true);
        lite.join(join);
        verify(player).sendMessage(LiteMode.NOTICE);
    }

    @Test void channelsRespectExistingAudienceAndStaffPermission() throws Exception {
        var lite = (LiteMode) start(null);
        var staff = mock(Player.class);
        var other = mock(Player.class);
        when(staff.hasPermission("vystormchat.channel.staff")).thenReturn(true);
        when(staff.getName()).thenReturn("Alex");
        var audience = new HashSet<>(Set.of(staff, other));
        var global = new AsyncPlayerChatEvent(true, other, "!100% ready", audience);
        lite.chat(global);
        assertEquals("[G] Alex: 100% ready", global.getFormat().formatted("Alex", global.getMessage()));
        assertEquals(Set.of(staff, other), audience);
        var secret = new AsyncPlayerChatEvent(true, staff, "# private", Set.copyOf(audience));
        lite.chat(secret);
        assertTrue(secret.isCancelled());
        verify(staff).sendMessage("[Staff] Alex: private");
        verify(other, never()).sendMessage(anyString());
        var denied = new AsyncPlayerChatEvent(true, other, "#private", audience);
        lite.chat(denied);
        assertTrue(denied.isCancelled());
    }
}
