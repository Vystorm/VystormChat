package at.esoren.vystormchat;

import static org.mockito.Mockito.*;

import at.esoren.vystormchat.showcase.Showcase;
import at.esoren.vystormchat.testing.TestCore;
import at.esoren.vystormchat.ui.Menu;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.schedule.TaskGroupInterface;
import java.lang.reflect.Field;
import java.util.List;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;

class DisableTest {
    @Test void disablingClosesShowcaseViewsAndChatMenusBeforeClickProtectionDisappears() throws Exception {
        ChatPlugin plugin = mock(ChatPlugin.class, withSettings().useConstructor((Object) null).defaultAnswer(CALLS_REAL_METHODS));
        API core = TestCore.api();
        TaskGroupInterface tasks = mock(TaskGroupInterface.class);
        when(core.tasks()).thenReturn(tasks);
        field(plugin, "core", core);
        Server server = mock(Server.class);
        doReturn(server).when(plugin).getServer();
        Player player = mock(Player.class), elsewhere = mock(Player.class);
        when(tasks.owns(player)).thenReturn(true);
        doReturn(List.of(player, elsewhere)).when(server).getOnlinePlayers();
        InventoryView view = mock(InventoryView.class);
        Inventory inventory = mock(Inventory.class);
        when(player.getOpenInventory()).thenReturn(view);
        when(elsewhere.getOpenInventory()).thenReturn(view);
        when(view.getTopInventory()).thenReturn(inventory);
        for (InventoryHolder holder : List.<InventoryHolder>of(new Showcase.View(), mock(Menu.class), mock(org.bukkit.block.Chest.class))) {
            when(inventory.getHolder()).thenReturn(holder);
            plugin.onDisable();
        }
        verify(player, times(2)).closeInventory();   // the [inv] copy and the chat menu, not a chest of the world
        verify(elsewhere, never()).closeInventory(); // Folia: a player of another region is not touched
    }

    private static void field(Object target, String name, Object value) throws Exception {
        Field field = ChatPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
