package at.esoren.vystormchat;

import Vystorm.vystorm_core.CoreApi;
import org.bukkit.Server;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Verifies full bootstrap behavior. Runs on any thread with isolated fixtures. */
class FullBootstrapTest {
    @Test void exposesTheActiveImplementation(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) {
        var host = mock(ChatBootstrap.class, CALLS_REAL_METHODS);
        doReturn(folder.toFile()).when(host).getDataFolder();
        doReturn(java.util.logging.Logger.getAnonymousLogger()).when(host).getLogger();
        try (var gate = mockStatic(CoreApi.class); var full = mockConstruction(ChatPlugin.class)) {
            gate.when(() -> CoreApi.atLeast(ChatBootstrap.MIN_CORE)).thenReturn(true);
            host.onEnable();
            assertSame(full.constructed().getFirst(), host.fullPlugin());
            host.onDisable();
            assertNull(host.fullPlugin());
        }
    }

    @Test void tooOldCoreDisablesThePlugin() {
        var host = mock(ChatBootstrap.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        var plugins = mock(PluginManager.class);
        doReturn(java.util.logging.Logger.getAnonymousLogger()).when(host).getLogger();
        doReturn(server).when(host).getServer();
        when(server.getPluginManager()).thenReturn(plugins);
        try (var gate = mockStatic(CoreApi.class); var full = mockConstruction(ChatPlugin.class)) {
            gate.when(() -> CoreApi.atLeast(ChatBootstrap.MIN_CORE)).thenReturn(false);
            host.onEnable();
            assertTrue(full.constructed().isEmpty());
            assertNull(host.fullPlugin());
            verify(plugins).disablePlugin(host);
        }
    }
}
