package com.example.christmassuit.command;

import com.example.christmassuit.ChristmasSuitPlugin;
import com.example.christmassuit.equipment.WearablePart;
import com.example.christmassuit.model.AccessoryDefinition;
import com.example.christmassuit.renderer.NativeDisplayRenderer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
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
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Explicit collection wardrobe: every owned accessory is shown as an individual selectable entry. */
public final class WearableMenu implements Listener {
    private static final int SIZE = 54;
    private static final int[] ITEM_SLOTS = java.util.stream.IntStream.range(0, 45).toArray();
    private static final int PREVIOUS_SLOT = 45;
    private static final int CLEAR_SLOT = 49;
    private static final int ADMIN_SLOT = 47;
    private static final int SHOP_SLOT = 51;
    private static final int NEXT_SLOT = 53;
    private static final int PAGE_SIZE = ITEM_SLOTS.length;

    private final ChristmasSuitPlugin plugin;
    private final NativeDisplayRenderer renderer;

    public WearableMenu(ChristmasSuitPlugin plugin, NativeDisplayRenderer renderer) {
        this.plugin = plugin;
        this.renderer = renderer;
    }

    public void open(Player player) { open(player, 0); }

    private void open(Player player, int requestedPage) {
        List<AccessoryDefinition> owned = getOwnedDefinitions(player.getUniqueId());
        int maxPage = Math.max(0, (owned.size() - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, maxPage));
        MenuHolder holder = new MenuHolder(player.getUniqueId(), page);
        Inventory inventory = Bukkit.createInventory(holder, SIZE,
            Component.text(plugin.text("配件管理面板  第" + (page + 1) + "/" + (maxPage + 1) + " 頁"), NamedTextColor.GOLD, TextDecoration.BOLD));
        holder.inventory = inventory;
        render(player, inventory, page, owned);
        player.openInventory(inventory);
    }

    private List<AccessoryDefinition> getOwnedDefinitions(UUID playerId) {
        Set<String> ownedIds = plugin.getCollectionManager().owned(playerId);
        List<AccessoryDefinition> result = new ArrayList<>();
        for (String id : ownedIds) {
            AccessoryDefinition definition = plugin.getModelManager().getAccessory(id);
            if (definition != null) result.add(definition);
        }
        result.sort(Comparator.comparing(AccessoryDefinition::suitId)
            .thenComparing(definition -> definition.part().ordinal())
            .thenComparing(AccessoryDefinition::id));
        return result;
    }

    private void render(Player player, Inventory inventory, int page, List<AccessoryDefinition> owned) {
        inventory.clear();
        int start = page * PAGE_SIZE;
        int end = Math.min(owned.size(), start + PAGE_SIZE);
        for (int index = start; index < end; index++) {
            AccessoryDefinition definition = owned.get(index);
            String equipped = plugin.getCollectionManager().equipped(player.getUniqueId(), definition.part());
            boolean active = definition.fullId().equals(equipped);
            int slot = ITEM_SLOTS[index - start];
            List<String> lore = new ArrayList<>();
            lore.add("套裝：" + definition.suitId());
            lore.add("部位：" + definition.part().displayName());
            lore.add(active ? "狀態：目前穿戴中" : "狀態：已收藏／未穿戴");
            lore.add("左鍵：穿戴此配件");
            lore.add("右鍵：卸下此部位");
            inventory.setItem(slot, createItem(definition.icon(), definition.displayName(), active, lore));
        }

        inventory.setItem(PREVIOUS_SLOT, createItem(Material.ARROW, "上一頁", false,
            List.of(page > 0 ? "點擊查看上一頁配件" : "已經是第一頁")));
        inventory.setItem(CLEAR_SLOT, createItem(Material.BARRIER, "全部卸下", false,
            List.of("卸下所有部位的配件", "不會刪除已收藏的配件")));
        inventory.setItem(49 - 1, createItem(Material.BOOK, "我的收藏", false,
            List.of("已收藏配件：" + owned.size(), "每個部位同時只能穿戴一件")));
        inventory.setItem(SHOP_SLOT, createItem(Material.CHEST, "套裝商城", false,
            List.of("前往抽獎箱取得更多配件", "點擊開啟商城")));
        if (plugin.hasAdminPermission(player)) {
            inventory.setItem(ADMIN_SLOT, createItem(Material.COMPARATOR, "管理中心", false,
                List.of("管理套裝、抽獎箱、歷年禮包與公告", "點擊開啟管理中心")));
        }
        inventory.setItem(NEXT_SLOT, createItem(Material.ARROW, "下一頁", false,
            List.of(end < owned.size() ? "點擊查看下一頁配件" : "已經是最後一頁")));
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof MenuHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!holder.owner.equals(player.getUniqueId())) return;
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;

        int slot = event.getRawSlot();
        if (slot == PREVIOUS_SLOT) {
            if (holder.page > 0) open(player, holder.page - 1);
            return;
        }
        if (slot == NEXT_SLOT) {
            int maxPage = Math.max(0, (getOwnedDefinitions(player.getUniqueId()).size() - 1) / PAGE_SIZE);
            if (holder.page < maxPage) open(player, holder.page + 1);
            return;
        }
        if (slot == CLEAR_SLOT) {
            plugin.getCollectionManager().clearEquipped(player.getUniqueId());
            player.sendMessage(Component.text(plugin.text("已卸下全部配件；收藏不會被刪除。"), NamedTextColor.YELLOW));
            changed(player, holder.page);
            return;
        }
        if (slot == SHOP_SLOT) {
            player.closeInventory();
            plugin.getShopManager().openShop(player);
            return;
        }
        if (slot == ADMIN_SLOT && plugin.hasAdminPermission(player)) {
            plugin.getShopManager().openAdminDashboard(player);
            return;
        }
        if (slot < 0 || slot >= PAGE_SIZE) return;

        List<AccessoryDefinition> owned = getOwnedDefinitions(player.getUniqueId());
        int index = holder.page * PAGE_SIZE + slot;
        if (index >= owned.size()) return;
        AccessoryDefinition selected = owned.get(index);
        ClickType click = event.getClick();
        if (click == ClickType.RIGHT || click == ClickType.SHIFT_RIGHT) {
            plugin.getCollectionManager().unequip(player.getUniqueId(), selected.part());
            player.sendMessage(Component.text(plugin.text("已卸下「") + selected.part().displayName() + "」部位。", NamedTextColor.YELLOW));
        } else {
            plugin.getCollectionManager().equip(player.getUniqueId(), selected.fullId());
            player.sendMessage(Component.text(plugin.text("已穿戴：「") + selected.displayName() + "」。", NamedTextColor.GREEN));
        }
        changed(player, holder.page);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof MenuHolder) event.setCancelled(true);
    }

    private void changed(Player player, int page) {
        renderer.refreshPlayer(player);
        plugin.getEffectManager().onEquipmentChanged(player);
        open(player, page);
    }

    private ItemStack createItem(Material material, String name, boolean enabled, List<String> loreLines) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(plugin.text(name + (enabled ? " [穿戴中]" : "")),
            enabled ? NamedTextColor.GREEN : NamedTextColor.YELLOW, TextDecoration.BOLD)
            .decoration(TextDecoration.ITALIC, false));
        meta.lore(loreLines.stream().map(line -> Component.text(plugin.text(line), NamedTextColor.GRAY)
            .decoration(TextDecoration.ITALIC, false)).toList());
        item.setItemMeta(meta);
        return item;
    }

    private static final class MenuHolder implements InventoryHolder {
        private final UUID owner;
        private final int page;
        private Inventory inventory;
        private MenuHolder(UUID owner, int page) { this.owner = owner; this.page = page; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
