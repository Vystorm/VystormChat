package at.esoren.vystormchat.ui;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.compat.InventoryCompatInterface;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** A chest menu whose slots run actions; items can never be taken out. Actions run one tick after the click. Server thread only. Internal, not API. */
public final class Menu implements InventoryHolder {
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();
    private Inventory inventory;

    @Override
    public Inventory getInventory() { return inventory; }

    /** Internal, not API. */
    public static Menu create(PlatformCompatInterface platform, Component title, int rows) {
        Menu menu = new Menu();
        menu.inventory = platform.createInventory(menu, Math.clamp(rows, 1, 6) * 9, title);
        return menu;
    }

    /** Internal, not API. */
    public void set(int slot, ItemStack item, BiConsumer<Player, ClickType> action) {
        if (slot < 0 || slot >= inventory.getSize()) return;
        inventory.setItem(slot, item);
        if (action != null) actions.put(slot, action);
    }

    /** Internal, not API. */
    public void open(Player player) { player.openInventory(inventory); }

    /** Internal, not API. */
    public static ItemStack item(PlatformCompatInterface platform, Lang lang, Player viewer, Material material, String nameKey, String loreKey, Object... placeholders) {
        ItemStack item = new ItemStack(material == null || !material.isItem() ? Material.PAPER : material);
        platform.editMeta(item, meta -> {
            platform.displayName(meta, plain(lang.component(viewer, nameKey, placeholders)));
            if (loreKey != null) platform.lore(meta, lines(lang.lines(viewer, loreKey, placeholders)));
        });
        return item;
    }

    /** Internal, not API. */
    public static Component plain(Component line) { return line.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE); }

    /** Internal, not API. */
    public static List<Component> lines(List<Component> lines) { return lines.stream().map(Menu::plain).toList(); }

    /** Internal, not API. */
    public static final class Clicks implements Listener {
        private final Vystorm.vystorm_core.schedule.TaskGroup tasks;
        private final InventoryCompatInterface inventories;

        /** Internal, not API. */
        public Clicks(Vystorm.vystorm_core.schedule.TaskGroup tasks, InventoryCompatInterface inventories) { this.tasks = tasks; this.inventories = inventories; }

        @EventHandler
        public void onClick(InventoryClickEvent event) {
            if (!(inventories.top(event.getView()).getHolder() instanceof Menu menu)) return;
            event.setCancelled(true);
            if (event.getClickedInventory() != inventories.top(event.getView()) || !(event.getWhoClicked() instanceof Player player)) return;
            BiConsumer<Player, ClickType> action = menu.actions.get(event.getSlot());
            ClickType click = event.getClick();
            if (action != null) tasks.entity(player, () -> { if (player.isOnline()) action.accept(player, click); });
        }

        @EventHandler
        public void onDrag(InventoryDragEvent event) {
            if (inventories.top(event.getView()).getHolder() instanceof Menu) event.setCancelled(true);
        }
    }
}
