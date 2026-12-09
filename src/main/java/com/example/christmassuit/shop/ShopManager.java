package com.example.christmassuit.shop;

import com.example.christmassuit.ChristmasSuitPlugin;
import com.example.christmassuit.collection.CollectionManager;
import com.example.christmassuit.economy.VaultEconomyHook;
import com.example.christmassuit.model.AccessoryDefinition;
import com.example.christmassuit.model.SuitDefinition;
import com.example.christmassuit.model.SuitModelManager;
import com.example.christmassuit.equipment.WearablePart;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.SoundCategory;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** Per-suit chest GUI crates, percentage prizes, Vault charge/refund and duplicate protection. */
public final class ShopManager implements Listener {
    private static final int OPEN_SLOT = 49;
    private static final int ADMIN_ADD_ITEM_SLOT = 49;
    private static final int[] CRATE_PREVIEW_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};
    private static final int[] ADMIN_PRIZE_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42};
    private static final int[] HISTORY_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};
    private static final DateTimeFormatter SCHEDULE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final ChristmasSuitPlugin plugin;
    private final SuitModelManager models;
    private final CollectionManager collections;
    private final VaultEconomyHook economy;
    private final Random random = new Random();
    private final Map<String, CrateDefinition> crates = new LinkedHashMap<>();
    private final Map<UUID, RollSession> activeRolls = new HashMap<>();
    private final Map<String, ArchivedCrate> archivedCrates = new LinkedHashMap<>();
    private final Map<UUID, ScheduleInput> pendingScheduleInputs = new ConcurrentHashMap<>();
    private final Map<UUID, PendingTextInput> pendingTextInputs = new ConcurrentHashMap<>();
    private BukkitTask archiveTask;
    private final File shopFolder;
    private final File historyFolder;
    private final File transactionFile;

    public ShopManager(ChristmasSuitPlugin plugin, SuitModelManager models,
                       CollectionManager collections, VaultEconomyHook economy) {
        this.plugin = plugin;
        this.models = models;
        this.collections = collections;
        this.economy = economy;
        this.shopFolder = new File(plugin.getDataFolder(), "shop");
        this.historyFolder = new File(shopFolder, "history");
        this.transactionFile = new File(plugin.getDataFolder(), "shop-transactions.yml");
    }

    public void reload() {
        crates.clear();
        archivedCrates.clear();
        if (!shopFolder.exists() && !shopFolder.mkdirs()) {
            plugin.getLogger().severe("Could not create shop folder.");
            return;
        }
        if (!historyFolder.exists() && !historyFolder.mkdirs()) {
            plugin.getLogger().severe("Could not create shop/history folder.");
            return;
        }

        File[] activeFiles = shopFolder.listFiles((dir, name) ->
            name.toLowerCase(Locale.ROOT).endsWith(".yml") && !name.equalsIgnoreCase("history"));
        if (activeFiles != null) {
            java.util.Arrays.sort(activeFiles, Comparator.comparing(File::getName));
            for (File file : activeFiles) {
                String suitId = file.getName().substring(0, file.getName().length() - 4).toLowerCase(Locale.ROOT);
                SuitDefinition suit = models.getSuit(suitId);
                if (suit == null) {
                    plugin.getLogger().warning("Shop file has no matching model package: " + file.getName());
                    continue;
                }
                CrateDefinition crate = loadCrate(file, suitId);
                if (crate == null) continue;
                if (crate.archived() || crate.hasExpired(System.currentTimeMillis())) {
                    archiveFile(file, crate);
                } else {
                    crates.put(suitId, crate);
                }
            }
        }

        File[] historyFiles = historyFolder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (historyFiles != null) {
            java.util.Arrays.sort(historyFiles, Comparator.comparing(File::getName));
            for (File file : historyFiles) {
                FileConfiguration yaml = YamlConfiguration.loadConfiguration(file);
                ConfigurationSection section = yaml.getConfigurationSection("crate");
                if (section == null) continue;
                String suitId = section.getString("suit-id", "").toLowerCase(Locale.ROOT);
                if (suitId.isBlank()) {
                    String fileId = file.getName().replaceFirst("(?i)\\.yml$", "");
                    int dash = fileId.lastIndexOf('-');
                    suitId = dash > 0 ? fileId.substring(0, dash) : fileId;
                }
                if (models.getSuit(suitId) == null) {
                    plugin.getLogger().warning("Archived crate has no matching model package: " + file.getName());
                    continue;
                }
                CrateDefinition crate = loadCrate(file, suitId);
                if (crate != null) {
                    crate = withArchive(crate, true, Math.max(crate.archivedAtMillis(), file.lastModified()));
                    archivedCrates.put(file.getName(), new ArchivedCrate(file.getName(), file, crate));
                }
            }
        }

        if (archiveTask != null) archiveTask.cancel();
        archiveTask = Bukkit.getScheduler().runTaskTimer(plugin, this::archiveExpiredCrates, 20L, 20L);
        plugin.getLogger().info("Loaded " + crates.size() + " active crate(s) and " + archivedCrates.size() + " historical crate(s).");
    }

    private CrateDefinition loadCrate(File file, String suitId) {
        FileConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = yaml.getConfigurationSection("crate");
        if (section == null || !section.getBoolean("enabled", true)) return null;
        double price = section.getDouble("price", 0);
        if (!Double.isFinite(price) || price < 0) {
            plugin.getLogger().warning("Invalid crate price in " + file.getName());
            return null;
        }
        List<CratePrize> prizes = parsePrizes(suitId, section.getMapList("loot"), file.getName());
        double total = prizes.stream().mapToDouble(CratePrize::probability).sum();
        boolean hasThankYou = prizes.stream().anyMatch(prize -> prize.type() == CratePrize.Type.NOTHING);
        if (prizes.isEmpty() || !hasThankYou || Math.abs(total - 100.0) > 0.0001) {
            plugin.getLogger().warning("Crate " + file.getName() + " requires a NOTHING prize and probabilities totaling 100% (current=" + total + "%).");
            return null;
        }
        List<Integer> rollingSlots = section.getIntegerList("animation.rolling-slots");
        if (rollingSlots.isEmpty()) rollingSlots = plugin.getConfig().getIntegerList("shop.animation.rolling-slots");
        if (rollingSlots.isEmpty()) rollingSlots = List.of(10, 11, 12, 13, 14, 15, 16);
        rollingSlots = rollingSlots.stream().filter(slot -> slot >= 0 && slot < 27).distinct().toList();
        int duration = section.getInt("animation.duration-ticks", plugin.getConfig().getInt("shop.animation.duration-ticks", 48));
        int interval = section.getInt("animation.frame-interval-ticks", plugin.getConfig().getInt("shop.animation.frame-interval-ticks", 2));
        ConfigurationSection schedule = section.getConfigurationSection("schedule");
        ConfigurationSection sounds = section.getConfigurationSection("animation.sounds");
        boolean scheduleEnabled = schedule != null && schedule.getBoolean("enabled", false);
        long startAt = Math.max(0L, schedule == null ? 0L : schedule.getLong("start-at", 0L));
        long endAt = Math.max(0L, schedule == null ? 0L : schedule.getLong("end-at", 0L));
        if (scheduleEnabled && startAt > 0 && endAt > 0 && startAt >= endAt) {
            plugin.getLogger().warning("Invalid schedule in " + file.getName() + ": start-at must be earlier than end-at.");
            return null;
        }
        return new CrateDefinition(suitId,
            section.getString("display-name", models.getSuit(suitId).displayName() + " 抽獎箱"),
            section.getString("icon", "CHEST"), price,
            section.getDouble("duplicate-refund-default", 0),
            Math.max(8, Math.min(400, duration)), Math.max(1, Math.min(20, interval)),
            section.getString("animation.style", "CLASSIC").toUpperCase(Locale.ROOT), rollingSlots, List.copyOf(prizes),
            scheduleEnabled, startAt, endAt,
            section.getBoolean("archived", false), Math.max(0L, section.getLong("archived-at", 0L)),
            sounds == null || sounds.getBoolean("enabled", true),
            sounds == null ? "minecraft:block.note_block.hat" : sounds.getString("tick", "minecraft:block.note_block.hat"),
            sounds == null ? "minecraft:ui.toast.challenge_complete" : sounds.getString("reward", "minecraft:ui.toast.challenge_complete"),
            sounds == null ? "minecraft:block.note_block.bass" : sounds.getString("miss", "minecraft:block.note_block.bass"),
            (float) Math.max(0.0, Math.min(2.0, sounds == null ? 0.65 : sounds.getDouble("volume", 0.65))),
            (float) Math.max(0.1, Math.min(2.0, sounds == null ? 1.0 : sounds.getDouble("pitch", 1.0)))
        );
    }

    private void archiveExpiredCrates() {
        long now = System.currentTimeMillis();
        for (String suitId : new ArrayList<>(crates.keySet())) {
            CrateDefinition crate = crates.get(suitId);
            if (crate == null || !crate.hasExpired(now)) continue;
            File activeFile = new File(shopFolder, suitId + ".yml");
            if (archiveFile(activeFile, crate)) {
                crates.remove(suitId);
                plugin.getLogger().info("Crate '" + suitId + "' expired and was moved to shop/history.");
            }
        }
    }

    private boolean archiveFile(File activeFile, CrateDefinition crate) {
        if (!historyFolder.exists() && !historyFolder.mkdirs()) return false;
        long archivedAt = System.currentTimeMillis();
        String archiveId = crate.suitId() + "-" + archivedAt + ".yml";
        File destination = new File(historyFolder, archiveId);
        FileConfiguration yaml = YamlConfiguration.loadConfiguration(activeFile);
        yaml.set("crate.suit-id", crate.suitId());
        yaml.set("crate.archived", true);
        yaml.set("crate.archived-at", archivedAt);
        try {
            yaml.save(activeFile);
            Files.move(activeFile.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
            CrateDefinition archived = withArchive(crate, true, archivedAt);
            archivedCrates.put(archiveId, new ArchivedCrate(archiveId, destination, archived));
            return true;
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "Could not archive expired crate " + crate.suitId(), ex);
            return false;
        }
    }

    private CrateDefinition withArchive(CrateDefinition c, boolean archived, long archivedAt) {
        return new CrateDefinition(c.suitId(), c.displayName(), c.iconName(), c.price(), c.duplicateRefundDefault(),
            c.animationDurationTicks(), c.animationIntervalTicks(), c.animationStyle(), c.rollingSlots(), c.prizes(),
            c.scheduleEnabled(), c.startAtMillis(), c.endAtMillis(), archived, archivedAt,
            c.animationSoundsEnabled(), c.animationTickSound(), c.animationRewardSound(), c.animationMissSound(),
            c.animationSoundVolume(), c.animationSoundPitch());
    }

    public int getCrateCount() { return crates.size(); }
    public int getArchivedCrateCount() { return archivedCrates.size(); }


    private static String value(Map<?, ?> map, String key, String fallback) {
        Object result = map.get(key);
        return result == null ? fallback : result.toString();
    }

    private List<CratePrize> parsePrizes(String suitId, List<Map<?, ?>> entries, String fileName) {
        List<CratePrize> prizes = new ArrayList<>();
        for (Map<?, ?> entry : entries) {
            try {
                String id = value(entry, "id", "prize_" + prizes.size());
                CratePrize.Type type = CratePrize.Type.valueOf(value(entry, "type", "NOTHING").toUpperCase(Locale.ROOT));
                String name = value(entry, "display-name", id);
                Material icon = Material.matchMaterial(value(entry, "icon", "CHEST"));
                if (icon == null || !icon.isItem()) icon = Material.CHEST;
                // Legacy weight is accepted only as a one-time compatibility fallback.
                double probability = number(entry.get("probability"), number(entry.get("weight"), 0));
                if (!Double.isFinite(probability) || probability < 0 || probability > 100) continue;
                String accessoryId = value(entry, "accessory", "");
                if (type == CratePrize.Type.ACCESSORY) {
                    AccessoryDefinition accessory = models.getAccessory(suitId + ":" + accessoryId);
                    if (accessory == null) {
                        plugin.getLogger().warning("Unknown accessory reward " + suitId + ":" + accessoryId + " in " + fileName);
                        continue;
                    }
                    name = value(entry, "display-name", accessory.displayName());
                }
                double amount = number(entry.get("amount"), 0);
                double duplicateRefund = number(entry.get("duplicate-refund"), -1);
                if (!Double.isFinite(amount) || amount < 0) continue;
                if (type == CratePrize.Type.MONEY && amount <= 0) continue;
                if (!Double.isFinite(duplicateRefund)) duplicateRefund = -1;
                ItemStack rewardItem = null;
                if (type == CratePrize.Type.ITEM) {
                    Object rawItem = entry.get("item");
                    if (rawItem instanceof Map<?, ?> serialized) {
                        try {
                            Map<String, Object> itemMap = new LinkedHashMap<>();
                            serialized.forEach((k, v) -> itemMap.put(String.valueOf(k), v));
                            rewardItem = ItemStack.deserialize(itemMap);
                        } catch (Exception ignored) { }
                    }
                    if (rewardItem == null || rewardItem.getType().isAir()) {
                        Material rewardMaterial = Material.matchMaterial(value(entry, "reward-material", icon.name()));
                        int rewardAmount = (int) number(entry.get("reward-amount"), 1);
                        if (rewardMaterial != null && rewardMaterial.isItem() && rewardAmount > 0) {
                            rewardItem = new ItemStack(rewardMaterial, Math.min(rewardAmount, rewardMaterial.getMaxStackSize()));
                        }
                    }
                    if (rewardItem == null || rewardItem.getType().isAir()) continue;
                    icon = rewardItem.getType();
                    // An omitted display-name means use the item's own custom name, or
                    // Minecraft's client-localized item translation instead of GOLD_INGOT.
                    String configuredName = value(entry, "display-name", "");
                    // Older builds persisted the raw enum ID as a fake display name.
                    // Treat that exact fallback as unset to restore Chinese client localization.
                    name = configuredName.equalsIgnoreCase(rewardItem.getType().name()) ? "" : configuredName;
                }
                prizes.add(new CratePrize(id, type, name, icon, probability, accessoryId, amount, duplicateRefund, rewardItem));
            } catch (Exception ex) {
                plugin.getLogger().warning("Skipping invalid loot entry in " + fileName + ": " + ex.getMessage());
            }
        }
        return prizes;
    }

    private static double number(Object raw, double fallback) {
        if (raw instanceof Number number) return number.doubleValue();
        if (raw == null) return fallback;
        try { return Double.parseDouble(raw.toString()); }
        catch (NumberFormatException ex) { return fallback; }
    }

    public void openShop(Player player) { openShop(player, 0); }

    private void openShop(Player player, int page) {
        if (!plugin.getConfig().getBoolean("shop.enabled", true)) {
            player.sendMessage(Component.text(plugin.text("商城目前已停用。"), NamedTextColor.RED));
            return;
        }
        if (plugin.getConfig().getBoolean("shop.require-vault", false) && !economy.isAvailable()) {
            player.sendMessage(Component.text(plugin.text("商城需要可用的 Vault Economy 提供者。"), NamedTextColor.RED));
            return;
        }
        List<CrateDefinition> entries = crates.values().stream().filter(crate -> crate.isAvailableAt(System.currentTimeMillis())).toList();
        int pageSize = 7;
        int pageCount = Math.max(1, (entries.size() + pageSize - 1) / pageSize);
        int safePage = Math.max(0, Math.min(page, pageCount - 1));
        ShopHolder holder = new ShopHolder(safePage);
        Inventory inventory = Bukkit.createInventory(holder, 27,
            Component.text(plugin.text("StyleForge｜造型工坊｜套裝商城 ") + (safePage + 1) + "/" + pageCount, NamedTextColor.GOLD, TextDecoration.BOLD));
        holder.inventory = inventory;
        int[] slots = {10, 11, 12, 13, 14, 15, 16};
        int startIndex = safePage * pageSize;
        for (int i = 0; i < pageSize && startIndex + i < entries.size(); i++) {
            CrateDefinition crate = entries.get(startIndex + i);
            Material icon = Material.matchMaterial(crate.iconName());
            if (icon == null || !icon.isItem()) icon = Material.CHEST;
            inventory.setItem(slots[i], item(icon, crate.displayName(), List.of(
                "套裝：" + crate.suitId(),
                "價格：" + economy.format(crate.price()),
                "獎池項目：" + crate.prizes().size(),
                "點擊查看抽獎箱"
            )));
            holder.suits.put(slots[i], crate.suitId());
        }
        if (entries.isEmpty()) inventory.setItem(13, item(Material.BARRIER, "目前沒有可用抽獎箱", List.of("請管理員檢查 shop/ 資料夾")));
        if (safePage > 0) inventory.setItem(18, item(Material.ARROW, "上一頁", List.of("回到第 " + safePage + " 頁")));
        if (safePage + 1 < pageCount) inventory.setItem(26, item(Material.ARROW, "下一頁", List.of("前往第 " + (safePage + 2) + " 頁")));
        player.openInventory(inventory);
    }

    private void openCrate(Player player, String suitId) {
        CrateDefinition crate = crates.get(suitId);
        if (crate == null) return;
        if (!crate.isAvailableAt(System.currentTimeMillis())) {
            player.sendMessage(Component.text(plugin.text("此禮包目前不在開放期間，已停止販售。"), NamedTextColor.RED));
            openShop(player);
            return;
        }
        CrateHolder holder = new CrateHolder(suitId);
        Inventory inventory = Bukkit.createInventory(holder, 54,
            Component.text(plugin.text(crate.displayName() + "｜獎品預覽"), NamedTextColor.GOLD, TextDecoration.BOLD));
        holder.inventory = inventory;
        int count = Math.min(CRATE_PREVIEW_SLOTS.length, crate.prizes().size());
        for (int i = 0; i < count; i++) {
            CratePrize prize = crate.prizes().get(i);
            ItemStack display = prizeDisplay(prize);
            inventory.setItem(CRATE_PREVIEW_SLOTS[i], display);
        }
        inventory.setItem(45, item(Material.ARROW, "返回商城", List.of("回到套裝抽獎箱列表")));
        inventory.setItem(49, item(Material.CHEST, "抽獎／購買", List.of(
            "價格：" + economy.format(crate.price()),
            "點擊後扣款並開始箱子動畫",
            "獎品預覽不會觸發抽獎",
            "機率總和：100%",
            "開放狀態：" + scheduleStatus(crate)
        )));
        inventory.setItem(53, item(Material.BARRIER, "關閉", List.of("關閉商城介面")));
        player.openInventory(inventory);
    }

    private ItemStack prizeDisplay(CratePrize prize) {
        ItemStack display = prize.rewardItem() == null ? new ItemStack(prize.icon()) : prize.rewardItem().clone();
        ItemMeta meta = display.getItemMeta();
        if (meta != null) {
            meta.displayName(prizeDisplayName(prize, display));
            List<Component> lore = new ArrayList<>();
            if (meta.lore() != null) {
                for (Component line : meta.lore()) {
                    if (!isHiddenPlayerPreviewLore(line)) lore.add(line);
                }
            }
            lore.add(Component.text(plugin.text("中獎機率：") + formatProbability(prize.probability()) + "%", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
            meta.lore(lore);
            display.setItemMeta(meta);
        }
        return display;
    }

    private Component prizeDisplayName(CratePrize prize, ItemStack itemStack) {
        String displayName = prize.displayName();
        if (prize.type() == CratePrize.Type.ITEM && (displayName == null || displayName.isBlank())) {
            ItemMeta originalMeta = itemStack == null ? null : itemStack.getItemMeta();
            if (originalMeta != null && originalMeta.hasDisplayName()) {
                displayName = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                    .serialize(originalMeta.displayName());
            } else {
                Material material = itemStack == null ? prize.icon() : itemStack.getType();
                String key = material == null ? "item.minecraft.paper" : "item.minecraft." + material.name().toLowerCase(Locale.ROOT);
                return Component.translatable(key).color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD)
                    .decoration(TextDecoration.ITALIC, false);
            }
        }
        String text = displayName == null || displayName.isBlank() ? prize.id() : plugin.text(displayName);
        // Normalize all prize names (built-in accessories and GUI-added physical items)
        // to the same gold/bold presentation while retaining the readable custom name.
        return Component.text(text, NamedTextColor.GOLD, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false);
    }

    private boolean isHiddenPlayerPreviewLore(Component line) {
        String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(line);
        return plain.startsWith(plugin.text("類型："))
            || plain.startsWith(plugin.text("中獎機率："))
            || plain.contains(plugin.text("抽獎動畫"));
    }

    private ItemStack prizeOutcomeDisplay(CratePrize prize) {
        ItemStack display = prize.rewardItem() == null ? new ItemStack(prize.icon()) : prize.rewardItem().clone();
        ItemMeta meta = display.getItemMeta();
        if (meta != null) {
            meta.displayName(prizeDisplayName(prize, display));
            List<Component> lore = new ArrayList<>();
            if (meta.lore() != null) lore.addAll(meta.lore());
            lore.add(Component.text(plugin.text("已發放物品獎勵"), NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
            meta.lore(lore);
            display.setItemMeta(meta);
        }
        return display;
    }

    private ItemStack prizeAnimationDisplay(CratePrize prize, Material iconOverride) {
        ItemStack base = prize.rewardItem() == null ? new ItemStack(prize.icon()) : prize.rewardItem().clone();
        ItemStack display = iconOverride == null || iconOverride == base.getType() ? base : new ItemStack(iconOverride);
        ItemMeta meta = display.getItemMeta();
        if (meta != null) {
            meta.displayName(prizeDisplayName(prize, base));
            display.setItemMeta(meta);
        }
        return display;
    }

    private String prizeTypeName(CratePrize.Type type) {
        return plugin.text(switch (type) {
            case ACCESSORY -> "配件獎品";
            case ITEM -> "物品獎品";
            case MONEY -> "金錢獎品";
            case NOTHING -> "銘謝惠顧";
        });
    }

    private static String formatProbability(double probability) {
        return String.format(Locale.ROOT, "%.2f", probability).replaceAll("\\.?0+$", "");
    }

    /** Opens a single, simple admin hub. Administrators can select any active or upcoming crate here. */
    public void openAdminDashboard(Player player) {
        openAdminDashboard(player, 0);
    }

    private void openAdminDashboard(Player player, int requestedPage) {
        if (!plugin.hasAdminPermission(player)) {
            player.sendMessage(Component.text(plugin.text("你沒有管理員權限。"), NamedTextColor.RED));
            return;
        }
        List<CrateDefinition> entries = new ArrayList<>(crates.values());
        entries.sort(Comparator.comparing(CrateDefinition::suitId));
        int pageSize = ADMIN_PRIZE_SLOTS.length;
        int pageCount = Math.max(1, (entries.size() + pageSize - 1) / pageSize);
        int page = Math.max(0, Math.min(requestedPage, pageCount - 1));
        AdminDashboardHolder holder = new AdminDashboardHolder(page);
        Inventory inventory = Bukkit.createInventory(holder, 54,
            Component.text(plugin.text("StyleForge｜造型工坊｜管理中心 ") + (page + 1) + "/" + pageCount, NamedTextColor.DARK_RED, TextDecoration.BOLD));
        holder.inventory = inventory;
        for (int i = 0; i < pageSize && page * pageSize + i < entries.size(); i++) {
            CrateDefinition crate = entries.get(page * pageSize + i);
            int slot = ADMIN_PRIZE_SLOTS[i];
            Material icon = Material.matchMaterial(crate.iconName());
            if (icon == null || !icon.isItem()) icon = Material.CHEST;
            String status = crate.isAvailableAt(System.currentTimeMillis()) ? "開放中" : scheduleStatus(crate);
            inventory.setItem(slot, item(icon, crate.displayName(), List.of(
                "套裝 ID：" + crate.suitId(),
                "狀態：" + status,
                "售價：" + economy.format(crate.price()),
                "獎品數：" + crate.prizes().size(),
                "點擊管理此抽獎箱"
            )));
            holder.suits.put(slot, crate.suitId());
        }
        if (entries.isEmpty()) inventory.setItem(22, item(Material.BARRIER, "尚未建立任何抽獎箱", List.of("新增套裝資料夾及 shop/<套裝ID>.yml 後重新載入")));
        inventory.setItem(45, item(Material.BOOKSHELF, "歷年禮包", List.of("查看已到期並歸檔的禮包")));
        inventory.setItem(46, item(Material.BELL, "公告設定", List.of("管理遊戲內及 Discord Webhook 完整套裝公告")));
        inventory.setItem(47, item(Material.CHEST, "玩家商城預覽", List.of("以一般玩家視角查看目前開放的禮包")));
        inventory.setItem(49, item(Material.REPEATER, "重新載入設定", List.of("重新讀取 config、模型、粒子及商城資料")));
        inventory.setItem(51, item(Material.PLAYER_HEAD, "玩家配件管理", List.of(
            "選擇玩家後分開管理穿戴狀態與持有配件",
            "刪除持有配件後，玩家必須重新抽獎取得"
        )));
        if (page > 0) inventory.setItem(48, item(Material.SPECTRAL_ARROW, "上一頁", List.of("回到第 " + page + " 頁")));
        inventory.setItem(53, item(Material.BARRIER, "關閉管理中心", List.of()));
        if (page + 1 < pageCount) inventory.setItem(50, item(Material.ARROW, "下一頁", List.of("前往第 " + (page + 2) + " 頁")));
        player.openInventory(inventory);
    }

    /** Opens the player selector from the main administration dashboard. */
    public void openPlayerAdminList(Player admin, int requestedPage) {
        if (!requireAdmin(admin)) return;
        List<UUID> players = new ArrayList<>(collections.knownPlayerUuids());
        players.sort(Comparator
            .comparing((UUID uuid) -> Bukkit.getPlayer(uuid) == null)
            .thenComparing(uuid -> collections.lastKnownName(uuid).toLowerCase(Locale.ROOT)));
        int pageSize = HISTORY_SLOTS.length;
        int pageCount = Math.max(1, (players.size() + pageSize - 1) / pageSize);
        int page = Math.max(0, Math.min(requestedPage, pageCount - 1));
        PlayerAdminListHolder holder = new PlayerAdminListHolder(page);
        Inventory inventory = Bukkit.createInventory(holder, 54,
            Component.text(plugin.text("玩家配件管理｜玩家列表 ") + (page + 1) + "/" + pageCount,
                NamedTextColor.DARK_RED, TextDecoration.BOLD));
        holder.inventory = inventory;
        for (int i = 0; i < pageSize && page * pageSize + i < players.size(); i++) {
            UUID uuid = players.get(page * pageSize + i);
            int slot = HISTORY_SLOTS[i];
            String name = collections.lastKnownName(uuid);
            Player online = Bukkit.getPlayer(uuid);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
            meta.setOwningPlayer(offline);
            meta.displayName(Component.text(plugin.text(name), NamedTextColor.GOLD, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
            List<String> lore = List.of(
                "UUID：" + uuid,
                online == null ? "狀態：離線玩家" : "狀態：目前在線",
                "已擁有配件：" + collections.owned(uuid).size() + " 件",
                "點擊管理這位玩家"
            );
            meta.lore(lore.stream().map(line -> Component.text(plugin.text(line), NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false)).toList());
            head.setItemMeta(meta);
            inventory.setItem(slot, head);
            holder.players.put(slot, uuid);
        }
        if (players.isEmpty()) inventory.setItem(22, item(Material.BARRIER, "目前沒有玩家資料", List.of(
            "玩家首次加入伺服器後會出現在這裡"
        )));
        if (page > 0) inventory.setItem(45, item(Material.SPECTRAL_ARROW, "上一頁", List.of("查看上一頁玩家")));
        inventory.setItem(49, item(Material.BARRIER, "返回管理中心", List.of("回到 StyleForge 管理中心")));
        if (page + 1 < pageCount) inventory.setItem(50, item(Material.ARROW, "下一頁", List.of("查看下一頁玩家")));
        inventory.setItem(53, item(Material.IRON_DOOR, "關閉", List.of()));
        admin.openInventory(inventory);
    }

    private void openPlayerManage(Player admin, UUID targetId, int returnListPage) {
        if (!requireAdmin(admin)) return;
        String targetName = collections.lastKnownName(targetId);
        Player target = Bukkit.getPlayer(targetId);
        PlayerManageHolder holder = new PlayerManageHolder(targetId, targetName, returnListPage);
        Inventory inventory = Bukkit.createInventory(holder, 27,
            Component.text(plugin.text("玩家管理｜") + targetName, NamedTextColor.DARK_RED, TextDecoration.BOLD));
        holder.inventory = inventory;
        inventory.setItem(11, item(Material.ARMOR_STAND, "穿戴狀態管理", List.of(
            "分別設定聖誕帽、雪人肩飾及背部拐杖糖",
            "只改變穿戴狀態，不會刪除玩家收藏",
            "目前在線：" + (target == null ? "否" : "是")
        )));
        inventory.setItem(15, item(Material.CHEST, "持有配件管理", List.of(
            "查看玩家已收藏的配件",
            "可透過 GUI 強制增加或永久刪除",
            "刪除收藏後，玩家必須重新抽獎取得"
        )));
        inventory.setItem(18, item(Material.ARROW, "返回玩家列表", List.of("選擇其他玩家")));
        inventory.setItem(26, item(Material.IRON_DOOR, "關閉", List.of()));
        admin.openInventory(inventory);
    }

    private void openPlayerWearParts(Player admin, UUID targetId, int returnListPage) {
        if (!requireAdmin(admin)) return;
        String targetName = collections.lastKnownName(targetId);
        PlayerWearPartsHolder holder = new PlayerWearPartsHolder(targetId, targetName, returnListPage);
        Inventory inventory = Bukkit.createInventory(holder, 27,
            Component.text(plugin.text("穿戴狀態管理｜") + targetName, NamedTextColor.DARK_RED, TextDecoration.BOLD));
        holder.inventory = inventory;
        WearablePart[] parts = WearablePart.values();
        int[] slots = {11, 13, 15};
        for (int i = 0; i < parts.length; i++) {
            WearablePart part = parts[i];
            String equipped = collections.equipped(targetId, part);
            String equippedName = equipped == null ? "未穿戴" : accessoryName(equipped);
            inventory.setItem(slots[i], item(part.icon(), part.displayName(), List.of(
                "目前穿戴：" + equippedName,
                "已收藏：" + collections.owned(targetId, part).size() + " 件",
                "點擊管理此部位的穿戴狀態"
            )));
            holder.parts.put(slots[i], part);
        }
        inventory.setItem(18, item(Material.ARROW, "返回玩家管理", List.of("回到玩家管理選單")));
        inventory.setItem(26, item(Material.IRON_DOOR, "關閉", List.of()));
        admin.openInventory(inventory);
    }

    private void openPlayerWearAccessories(Player admin, UUID targetId, WearablePart part, int requestedPage, int returnListPage) {
        if (!requireAdmin(admin)) return;
        String targetName = collections.lastKnownName(targetId);
        List<AccessoryDefinition> accessories = collections.owned(targetId, part);
        int pageSize = ADMIN_PRIZE_SLOTS.length;
        int pageCount = Math.max(1, (accessories.size() + pageSize - 1) / pageSize);
        int page = Math.max(0, Math.min(requestedPage, pageCount - 1));
        PlayerWearAccessoriesHolder holder = new PlayerWearAccessoriesHolder(targetId, targetName, part, page, returnListPage);
        Inventory inventory = Bukkit.createInventory(holder, 54,
            Component.text(plugin.text("玩家穿戴管理｜") + targetName + "｜" + part.displayName() + " " + (page + 1) + "/" + pageCount,
                NamedTextColor.DARK_RED, TextDecoration.BOLD));
        holder.inventory = inventory;
        String equipped = collections.equipped(targetId, part);
        for (int i = 0; i < pageSize && page * pageSize + i < accessories.size(); i++) {
            AccessoryDefinition accessory = accessories.get(page * pageSize + i);
            int slot = ADMIN_PRIZE_SLOTS[i];
            boolean active = accessory.fullId().equals(equipped);
            inventory.setItem(slot, item(safeIcon(accessory), accessory.displayName(), List.of(
                "套裝：" + accessory.suitId(),
                "配件 ID：" + accessory.id(),
                active ? "狀態：目前穿戴中" : "狀態：已收藏／未穿戴",
                active ? "再次點擊可卸下此部位" : "點擊即可替玩家穿戴"
            )));
            holder.accessories.put(slot, accessory.fullId());
        }
        if (accessories.isEmpty()) inventory.setItem(22, item(Material.BARRIER, "玩家沒有此部位的配件", List.of(
            "可到持有配件管理中查看或增加收藏"
        )));
        inventory.setItem(45, item(Material.ARROW, "返回部位列表", List.of("返回帽子、肩飾及背飾管理")));
        if (page > 0) inventory.setItem(48, item(Material.SPECTRAL_ARROW, "上一頁", List.of("查看上一頁配件")));
        inventory.setItem(49, item(Material.BARRIER, "卸下此部位", List.of(
            "只清除目前穿戴狀態",
            "不會刪除玩家擁有的配件"
        )));
        if (page + 1 < pageCount) inventory.setItem(50, item(Material.ARROW, "下一頁", List.of("查看下一頁配件")));
        inventory.setItem(53, item(Material.IRON_DOOR, "關閉", List.of()));
        admin.openInventory(inventory);
    }

    private void openPlayerOwnedAccessories(Player admin, UUID targetId, int requestedPage, int returnListPage) {
        if (!requireAdmin(admin)) return;
        String targetName = collections.lastKnownName(targetId);
        List<String> owned = collections.owned(targetId).stream().sorted().toList();
        int pageSize = ADMIN_PRIZE_SLOTS.length;
        int pageCount = Math.max(1, (owned.size() + pageSize - 1) / pageSize);
        int page = Math.max(0, Math.min(requestedPage, pageCount - 1));
        PlayerOwnedAccessoriesHolder holder = new PlayerOwnedAccessoriesHolder(targetId, targetName, page, returnListPage);
        Inventory inventory = Bukkit.createInventory(holder, 54,
            Component.text(plugin.text("玩家持有配件｜") + targetName + " " + (page + 1) + "/" + pageCount,
                NamedTextColor.DARK_RED, TextDecoration.BOLD));
        holder.inventory = inventory;
        for (int i = 0; i < pageSize && page * pageSize + i < owned.size(); i++) {
            String fullId = owned.get(page * pageSize + i);
            AccessoryDefinition accessory = models.getAccessory(fullId);
            int slot = ADMIN_PRIZE_SLOTS[i];
            if (accessory == null) {
                inventory.setItem(slot, item(Material.PAPER, fullId, List.of("資料中的配件目前未載入模型", "點擊可檢查並移除這筆收藏")));
            } else {
                String equipped = collections.equipped(targetId, accessory.part());
                boolean active = fullId.equals(equipped);
                inventory.setItem(slot, item(safeIcon(accessory), accessory.displayName(), List.of(
                    "套裝：" + accessory.suitId(),
                    "部位：" + accessory.part().displayName(),
                    active ? "目前穿戴中" : "已收藏／未穿戴",
                    "點擊後確認永久刪除",
                    "刪除後必須重新抽獎取得"
                )));
            }
            holder.accessories.put(slot, fullId);
        }
        if (owned.isEmpty()) inventory.setItem(22, item(Material.BARRIER, "玩家目前沒有任何收藏配件", List.of(
            "可以點擊下方按鈕，從所有已載入配件中增加"
        )));
        inventory.setItem(45, item(Material.ARROW, "返回玩家管理", List.of("回到穿戴狀態／持有配件選單")));
        if (page > 0) inventory.setItem(48, item(Material.SPECTRAL_ARROW, "上一頁", List.of("查看上一頁收藏")));
        inventory.setItem(49, item(Material.EMERALD, "新增配件到玩家收藏", List.of(
            "選擇要直接加入玩家帳號的配件",
            "此操作不會消耗抽獎箱或貨幣"
        )));
        if (page + 1 < pageCount) inventory.setItem(50, item(Material.ARROW, "下一頁", List.of("查看下一頁收藏")));
        inventory.setItem(53, item(Material.IRON_DOOR, "關閉", List.of()));
        admin.openInventory(inventory);
    }

    private void openPlayerAddAccessories(Player admin, UUID targetId, int requestedPage, int returnPage, int returnListPage) {
        if (!requireAdmin(admin)) return;
        String targetName = collections.lastKnownName(targetId);
        List<AccessoryDefinition> candidates = models.getAccessories().stream()
            .filter(accessory -> !collections.owns(targetId, accessory.fullId()))
            .sorted(Comparator.comparing(AccessoryDefinition::suitId).thenComparing(AccessoryDefinition::id))
            .toList();
        int pageSize = ADMIN_PRIZE_SLOTS.length;
        int pageCount = Math.max(1, (candidates.size() + pageSize - 1) / pageSize);
        int page = Math.max(0, Math.min(requestedPage, pageCount - 1));
        PlayerAddAccessoriesHolder holder = new PlayerAddAccessoriesHolder(targetId, targetName, page, returnPage, returnListPage);
        Inventory inventory = Bukkit.createInventory(holder, 54,
            Component.text(plugin.text("新增玩家配件｜") + targetName + " " + (page + 1) + "/" + pageCount,
                NamedTextColor.DARK_RED, TextDecoration.BOLD));
        holder.inventory = inventory;
        for (int i = 0; i < pageSize && page * pageSize + i < candidates.size(); i++) {
            AccessoryDefinition accessory = candidates.get(page * pageSize + i);
            int slot = ADMIN_PRIZE_SLOTS[i];
            inventory.setItem(slot, item(safeIcon(accessory), accessory.displayName(), List.of(
                "套裝：" + accessory.suitId(),
                "部位：" + accessory.part().displayName(),
                "配件 ID：" + accessory.id(),
                "點擊直接加入玩家收藏"
            )));
            holder.accessories.put(slot, accessory.fullId());
        }
        if (candidates.isEmpty()) inventory.setItem(22, item(Material.BARRIER, "沒有可新增的配件", List.of(
            "玩家已擁有目前所有已載入的配件"
        )));
        inventory.setItem(45, item(Material.ARROW, "返回持有配件", List.of("回到玩家收藏列表")));
        if (page > 0) inventory.setItem(48, item(Material.SPECTRAL_ARROW, "上一頁", List.of("查看上一頁配件")));
        if (page + 1 < pageCount) inventory.setItem(50, item(Material.ARROW, "下一頁", List.of("查看下一頁配件")));
        inventory.setItem(53, item(Material.IRON_DOOR, "關閉", List.of()));
        admin.openInventory(inventory);
    }

    private void openPlayerRemoveConfirm(Player admin, UUID targetId, String fullId, int returnPage, int returnListPage) {
        if (!requireAdmin(admin)) return;
        String targetName = collections.lastKnownName(targetId);
        AccessoryDefinition accessory = models.getAccessory(fullId);
        String display = accessory == null ? fullId : accessory.displayName();
        PlayerRemoveConfirmHolder holder = new PlayerRemoveConfirmHolder(targetId, targetName, fullId, returnPage, returnListPage);
        Inventory inventory = Bukkit.createInventory(holder, 27,
            Component.text(plugin.text("確認刪除玩家配件｜") + targetName, NamedTextColor.DARK_RED, TextDecoration.BOLD));
        holder.inventory = inventory;
        inventory.setItem(11, item(Material.RED_CONCRETE, "確認永久刪除", List.of(
            "配件：" + display,
            "玩家：" + targetName,
            "此操作會刪除永久收藏紀錄",
            "玩家之後必須重新抽獎才能取得"
        )));
        inventory.setItem(15, item(Material.LIME_CONCRETE, "取消刪除", List.of("保留玩家收藏，不做任何修改")));
        inventory.setItem(18, item(Material.ARROW, "返回收藏列表", List.of("不刪除配件")));
        admin.openInventory(inventory);
    }

    private boolean requireAdmin(Player player) {
        if (plugin.hasAdminPermission(player)) return true;
        player.sendMessage(Component.text(plugin.text("你沒有管理員權限。"), NamedTextColor.RED));
        return false;
    }

    private String accessoryName(String fullId) {
        AccessoryDefinition accessory = models.getAccessory(fullId);
        return accessory == null ? fullId : accessory.displayName();
    }

    private Material safeIcon(AccessoryDefinition accessory) {
        Material icon = accessory.icon();
        return icon != null && icon.isItem() ? icon : Material.CHEST;
    }

    private void refreshManagedPlayer(UUID targetId) {
        Player target = Bukkit.getPlayer(targetId);
        if (target == null) return;
        plugin.getRenderer().refreshPlayer(target);
        plugin.getEffectManager().onEquipmentChanged(target);
    }

    public void openCrateAdmin(Player player, String suitId) {
        if (!plugin.hasAdminPermission(player)) {
            player.sendMessage(Component.text(plugin.text("你沒有管理員權限。"), NamedTextColor.RED));
            return;
        }
        CrateDefinition crate = crates.get(suitId.toLowerCase(Locale.ROOT));
        if (crate == null) {
            player.sendMessage(Component.text(plugin.text("找不到這個套裝的抽獎箱：") + suitId, NamedTextColor.RED));
            return;
        }
        // Opening the admin command never consumes a held stack. Add prizes using
        // the dedicated GUI import button, which saves successfully before consuming it.
        openCrateAdminInventory(player, crate);
    }

    private void openCrateAdminInventory(Player player, CrateDefinition crate) {
        AdminCrateHolder holder = new AdminCrateHolder(crate.suitId());
        Inventory inventory = Bukkit.createInventory(holder, 54,
            Component.text(plugin.text("商城管理｜") + crate.displayName(), NamedTextColor.DARK_RED, TextDecoration.BOLD));
        holder.inventory = inventory;
        for (int i = 0; i < Math.min(ADMIN_PRIZE_SLOTS.length, crate.prizes().size()); i++) {
            CratePrize prize = crate.prizes().get(i);
            int slot = ADMIN_PRIZE_SLOTS[i];
            List<String> lore = new ArrayList<>();
            lore.add("類型：" + prizeTypeName(prize.type()));
            lore.add("中獎機率：" + formatProbability(prize.probability()) + "%");
            if (prize.type() == CratePrize.Type.ACCESSORY) lore.add("重複退款：" + formatProbability(prize.duplicateRefund() >= 0 ? prize.duplicateRefund() : crate.duplicateRefundDefault()));
            lore.add("點擊：編輯／刪除此獎品");
            ItemStack prizeItem = prizeAnimationDisplay(prize, null);
            ItemMeta prizeMeta = prizeItem.getItemMeta();
            if (prizeMeta != null) {
                List<Component> prizeLore = new ArrayList<>();
                if (prizeMeta.lore() != null) prizeLore.addAll(prizeMeta.lore());
                lore.forEach(line -> prizeLore.add(Component.text(plugin.text(line), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
                prizeMeta.lore(prizeLore);
                prizeItem.setItemMeta(prizeMeta);
            }
            inventory.setItem(slot, prizeItem);
            holder.prizes.put(slot, prize.id());
        }
        inventory.setItem(45, item(Material.ARROW, "返回管理中心", List.of("返回套裝管理選單")));
        inventory.setItem(46, item(Material.NAME_TAG, "設定抽獎箱中文名稱", List.of(
            "目前名稱：" + crate.displayName(), "點擊後在聊天欄輸入新名稱", "支援繁體中文及其他 Unicode 文字")));
        inventory.setItem(43, item(Material.BOOKSHELF, "歷年禮包紀錄", List.of("已過期禮包不會出現在一般商城", "點擊查看歷史檔案")));
        inventory.setItem(44, item(Material.CLOCK, "禮包開放日期", List.of(
            "狀態：" + scheduleStatus(crate),
            "開始：" + formatScheduleTime(crate.startAtMillis()),
            "結束：" + formatScheduleTime(crate.endAtMillis()),
            "點擊設定日期區間"
        )));
        inventory.setItem(47, item(Material.REDSTONE, "抽獎價格 -10", List.of("目前價格：" + economy.format(crate.price()), "左鍵減少 10")));
        inventory.setItem(48, item(Material.REDSTONE_TORCH, "抽獎價格 -1", List.of("目前價格：" + economy.format(crate.price()), "左鍵減少 1")));
        inventory.setItem(49, item(Material.HOPPER, "透過背包 GUI 新增獎品", List.of(
            "點擊後直接從下方玩家背包選擇物品",
            "會複製完整物品資料、名稱、附魔及數量",
            "不會消耗玩家背包中的原物品",
            "新增機率預設 1%，由銘謝惠顧扣除"
        )));
        inventory.setItem(50, item(Material.GOLD_NUGGET, "抽獎價格 +1", List.of("目前價格：" + economy.format(crate.price()), "左鍵增加 1")));
        inventory.setItem(51, item(Material.GOLD_INGOT, "抽獎價格 +10", List.of("目前價格：" + economy.format(crate.price()), "左鍵增加 10")));
        inventory.setItem(52, item(Material.CLOCK, "抽獎動畫設定", List.of(
            "動畫樣式：" + crate.animationStyle(),
            "動畫長度：" + crate.animationDurationTicks() + " ticks",
            "播放間隔：" + crate.animationIntervalTicks() + " ticks",
            "點擊進入動畫設定"
        )));
        inventory.setItem(53, item(Material.BOOK, "管理面板說明", List.of(
            "點擊獎品：編輯機率／退款／刪除",
            "點擊漏斗後從玩家背包選取物品：新增獎品",
            "價格、動畫、音效、日期及歷年紀錄皆可由 GUI 管理",
            "過期禮包會自動歸檔，不再販售",
            "所有獎品機率總和固定為 100%"
        )));
        player.openInventory(inventory);
    }


    public void openHistory(Player player, int requestedPage) {
        if (!plugin.hasAdminPermission(player)) {
            player.sendMessage(Component.text(plugin.text("你沒有管理員權限。"), NamedTextColor.RED));
            return;
        }
        List<ArchivedCrate> entries = new ArrayList<>(archivedCrates.values());
        entries.sort(Comparator.comparingLong((ArchivedCrate value) -> value.crate().archivedAtMillis()).reversed());
        int pageSize = HISTORY_SLOTS.length;
        int pageCount = Math.max(1, (entries.size() + pageSize - 1) / pageSize);
        int page = Math.max(0, Math.min(requestedPage, pageCount - 1));
        HistoryHolder holder = new HistoryHolder(page);
        Inventory inventory = Bukkit.createInventory(holder, 54,
            Component.text(plugin.text("StyleForge｜造型工坊｜歷年禮包 ") + (page + 1) + "/" + pageCount, NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        holder.inventory = inventory;
        for (int index = 0; index < pageSize && page * pageSize + index < entries.size(); index++) {
            ArchivedCrate entry = entries.get(page * pageSize + index);
            int slot = HISTORY_SLOTS[index];
            inventory.setItem(slot, item(Material.BOOK, entry.crate().displayName(), List.of(
                "套裝：" + entry.crate().suitId(),
                "歸檔時間：" + formatScheduleTime(entry.crate().archivedAtMillis()),
                "價格：" + economy.format(entry.crate().price()),
                "獎品項目：" + entry.crate().prizes().size(),
                "歷史紀錄不會向一般玩家販售",
                "點擊查看或重新開放"
            )));
            holder.entries.put(slot, entry.key());
        }
        if (entries.isEmpty()) inventory.setItem(22, item(Material.BARRIER, "目前沒有歷年禮包", List.of("禮包到期後會自動歸檔至 shop/history/")));
        inventory.setItem(45, item(Material.ARROW, "返回管理中心", List.of("返回套裝管理選單")));
        if (page > 0) inventory.setItem(48, item(Material.SPECTRAL_ARROW, "上一頁", List.of()));
        inventory.setItem(49, item(Material.BARRIER, "關閉", List.of()));
        if (page + 1 < pageCount) inventory.setItem(50, item(Material.ARROW, "下一頁", List.of()));
        player.openInventory(inventory);
    }

    private void openHistoryDetail(Player player, String archiveKey) {
        ArchivedCrate entry = archivedCrates.get(archiveKey);
        if (entry == null) return;
        HistoryDetailHolder holder = new HistoryDetailHolder(archiveKey);
        Inventory inventory = Bukkit.createInventory(holder, 27,
            Component.text(plugin.text("歷年禮包｜") + entry.crate().displayName(), NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        holder.inventory = inventory;
        inventory.setItem(4, item(Material.BOOK, entry.crate().displayName(), List.of(
            "套裝：" + entry.crate().suitId(),
            "歸檔時間：" + formatScheduleTime(entry.crate().archivedAtMillis()),
            "舊開放期間：" + formatScheduleTime(entry.crate().startAtMillis()) + " 至 " + formatScheduleTime(entry.crate().endAtMillis()),
            "此紀錄不會出現在玩家商城"
        )));
        inventory.setItem(22, item(Material.EMERALD, "重新開放此禮包", List.of(
            "建立新的商城設定副本",
            "保留這份歷史紀錄",
            "重新開放後預設為不限時，之後可再設定日期"
        )));
        inventory.setItem(26, item(Material.ARROW, "返回歷年紀錄", List.of()));
        player.openInventory(inventory);
    }

    private void restoreArchived(Player player, String archiveKey) {
        ArchivedCrate entry = archivedCrates.get(archiveKey);
        if (entry == null) return;
        if (crates.containsKey(entry.crate().suitId())) {
            player.sendMessage(Component.text(plugin.text("這個套裝已有正在販售的抽獎箱，不能同時重新開放。"), NamedTextColor.RED));
            openHistoryDetail(player, archiveKey);
            return;
        }
        CrateDefinition old = entry.crate();
        CrateDefinition restored = new CrateDefinition(old.suitId(), old.displayName(), old.iconName(), old.price(),
            old.duplicateRefundDefault(), old.animationDurationTicks(), old.animationIntervalTicks(), old.animationStyle(),
            old.rollingSlots(), old.prizes(), false, 0L, 0L, false, 0L,
            old.animationSoundsEnabled(), old.animationTickSound(), old.animationRewardSound(), old.animationMissSound(),
            old.animationSoundVolume(), old.animationSoundPitch());
        if (saveCrate(restored)) {
            crates.put(restored.suitId(), restored);
            player.sendMessage(Component.text(plugin.text("已重新建立販售中的禮包副本；歷史紀錄仍保留。請到日期設定重新設定限時。"), NamedTextColor.GREEN));
            openCrateAdminInventory(player, restored);
        } else {
            player.sendMessage(Component.text(plugin.text("重新開放失敗，無法寫入 shop/ 設定檔。"), NamedTextColor.RED));
        }
    }

    private void openScheduleEditor(Player player, CrateDefinition crate) {
        ScheduleEditorHolder holder = new ScheduleEditorHolder(crate.suitId());
        Inventory inventory = Bukkit.createInventory(holder, 27,
            Component.text(plugin.text("禮包開放期間｜") + crate.displayName(), NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        holder.inventory = inventory;
        inventory.setItem(4, item(Material.CLOCK, "目前狀態：" + scheduleStatus(crate), List.of(
            "時區：" + scheduleZone(),
            "開始：" + formatScheduleTime(crate.startAtMillis()),
            "結束：" + formatScheduleTime(crate.endAtMillis()),
            "開始時間包含該分鐘；結束時間到達即停止販售"
        )));
        inventory.setItem(10, item(crate.scheduleEnabled() ? Material.LIME_DYE : Material.GRAY_DYE,
            crate.scheduleEnabled() ? "限時機制：啟用" : "限時機制：停用", List.of("點擊切換")));
        inventory.setItem(11, item(Material.WRITABLE_BOOK, "設定開始時間", List.of("點擊後在聊天輸入 yyyy-MM-dd HH:mm", "輸入 clear 可清除")));
        inventory.setItem(12, item(Material.CLOCK, "開始時間設為現在", List.of("立即開始販售")));
        inventory.setItem(13, item(Material.REDSTONE_TORCH, "開始時間 -1 天", List.of(formatScheduleTime(crate.startAtMillis()))));
        inventory.setItem(14, item(Material.GOLD_NUGGET, "開始時間 +1 天", List.of(formatScheduleTime(crate.startAtMillis()))));
        inventory.setItem(15, item(Material.WRITABLE_BOOK, "設定結束時間", List.of("點擊後在聊天輸入 yyyy-MM-dd HH:mm", "輸入 clear 可清除")));
        inventory.setItem(16, item(Material.CLOCK, "結束時間設為現在", List.of("立即停止販售並加入歷年紀錄")));
        inventory.setItem(19, item(Material.REDSTONE_TORCH, "結束時間 -1 天", List.of(formatScheduleTime(crate.endAtMillis()))));
        inventory.setItem(20, item(Material.GOLD_NUGGET, "結束時間 +1 天", List.of(formatScheduleTime(crate.endAtMillis()))));
        inventory.setItem(21, item(Material.EMERALD, "快速設定：現在起 1 天", List.of("開始=現在，結束=現在+1天")));
        inventory.setItem(22, item(Material.DIAMOND, "快速設定：現在起 7 天", List.of("開始=現在，結束=現在+7天")));
        inventory.setItem(23, item(Material.NETHER_STAR, "快速設定：現在起 30 天", List.of("開始=現在，結束=現在+30天")));
        inventory.setItem(24, item(Material.MILK_BUCKET, "清除開始限制", List.of("不限開始日期")));
        inventory.setItem(25, item(Material.WATER_BUCKET, "清除結束限制", List.of("不限結束日期")));
        inventory.setItem(26, item(Material.ARROW, "返回商城管理", List.of()));
        player.openInventory(inventory);
    }

    private void requestScheduleInput(Player player, String suitId, ScheduleInput.Target target) {
        pendingScheduleInputs.put(player.getUniqueId(), new ScheduleInput(suitId, target));
        player.closeInventory();
        player.sendMessage(Component.text(plugin.text("輸入日期時間 yyyy-MM-dd HH:mm（") + scheduleZone() + "），clear 清除，cancel 取消。", NamedTextColor.YELLOW));
    }

    private ZoneId scheduleZone() {
        try { return ZoneId.of(plugin.getConfig().getString("shop.timezone", "Asia/Taipei")); }
        catch (Exception ex) { return ZoneId.systemDefault(); }
    }

    private String formatScheduleTime(long millis) {
        return millis <= 0 ? "不限" : SCHEDULE_FORMAT.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), scheduleZone()));
    }

    private long parseScheduleTime(String value) {
        return LocalDateTime.parse(value, SCHEDULE_FORMAT).atZone(scheduleZone()).toInstant().toEpochMilli();
    }

    private String scheduleStatus(CrateDefinition crate) {
        if (crate.archived()) return "已歸檔";
        if (!crate.scheduleEnabled()) return "不限時／永久開放";
        long now = System.currentTimeMillis();
        if (crate.startAtMillis() > 0 && now < crate.startAtMillis()) return "尚未開始";
        if (crate.endAtMillis() > 0 && now >= crate.endAtMillis()) return "已過期／等待歸檔";
        return "開放中";
    }

    private void updateSchedule(Player player, String suitId, boolean enabled, long startAt, long endAt) {
        CrateDefinition c = crates.get(suitId);
        if (c == null) return;
        if (startAt > 0 && endAt > 0 && startAt >= endAt) {
            player.sendMessage(Component.text(plugin.text("開始時間必須早於結束時間，設定未保存。"), NamedTextColor.RED));
            openScheduleEditor(player, c);
            return;
        }
        CrateDefinition updated = new CrateDefinition(c.suitId(), c.displayName(), c.iconName(), c.price(),
            c.duplicateRefundDefault(), c.animationDurationTicks(), c.animationIntervalTicks(), c.animationStyle(), c.rollingSlots(), c.prizes(),
            enabled, startAt, endAt, false, 0L, c.animationSoundsEnabled(), c.animationTickSound(),
            c.animationRewardSound(), c.animationMissSound(), c.animationSoundVolume(), c.animationSoundPitch());
        saveAndApply(player, updated, () -> openScheduleEditor(player, crates.get(suitId)));
    }

    private void toggleAnimationSounds(Player player, String suitId) {
        CrateDefinition c = crates.get(suitId);
        if (c == null) return;
        CrateDefinition updated = new CrateDefinition(c.suitId(), c.displayName(), c.iconName(), c.price(),
            c.duplicateRefundDefault(), c.animationDurationTicks(), c.animationIntervalTicks(), c.animationStyle(), c.rollingSlots(), c.prizes(),
            c.scheduleEnabled(), c.startAtMillis(), c.endAtMillis(), c.archived(), c.archivedAtMillis(),
            !c.animationSoundsEnabled(), c.animationTickSound(), c.animationRewardSound(), c.animationMissSound(),
            c.animationSoundVolume(), c.animationSoundPitch());
        saveAndApply(player, updated, () -> openAnimationEditor(player, crates.get(suitId)));
    }

    private enum SoundTarget { TICK, REWARD, MISS }

    private void cycleAnimationSound(Player player, String suitId, SoundTarget target) {
        CrateDefinition c = crates.get(suitId);
        if (c == null) return;
        List<String> sounds = switch (target) {
            case TICK -> List.of("minecraft:block.note_block.hat", "minecraft:block.note_block.pling",
                "minecraft:block.note_block.bell", "minecraft:block.note_block.harp");
            case REWARD -> List.of("minecraft:ui.toast.challenge_complete", "minecraft:entity.player.levelup",
                "minecraft:entity.experience_orb.pickup", "minecraft:block.note_block.chime");
            case MISS -> List.of("minecraft:block.note_block.bass", "minecraft:block.note_block.didgeridoo",
                "minecraft:block.note_block.basedrum", "minecraft:block.note_block.bass");
        };
        String current = switch (target) {
            case TICK -> c.animationTickSound();
            case REWARD -> c.animationRewardSound();
            case MISS -> c.animationMissSound();
        };
        int index = sounds.indexOf(current);
        String next = sounds.get((index + 1 + sounds.size()) % sounds.size());
        CrateDefinition updated = new CrateDefinition(c.suitId(), c.displayName(), c.iconName(), c.price(),
            c.duplicateRefundDefault(), c.animationDurationTicks(), c.animationIntervalTicks(), c.animationStyle(),
            c.rollingSlots(), c.prizes(), c.scheduleEnabled(), c.startAtMillis(), c.endAtMillis(), c.archived(),
            c.archivedAtMillis(), c.animationSoundsEnabled(),
            target == SoundTarget.TICK ? next : c.animationTickSound(),
            target == SoundTarget.REWARD ? next : c.animationRewardSound(),
            target == SoundTarget.MISS ? next : c.animationMissSound(),
            c.animationSoundVolume(), c.animationSoundPitch());
        saveAndApply(player, updated, () -> openAnimationEditor(player, crates.get(suitId)));
    }

    private void adjustAnimationSound(Player player, String suitId, float volumeDelta, float pitchDelta) {
        CrateDefinition c = crates.get(suitId);
        if (c == null) return;
        float volume = Math.max(0.0F, Math.min(2.0F, Math.round((c.animationSoundVolume() + volumeDelta) * 10.0F) / 10.0F));
        float pitch = Math.max(0.1F, Math.min(2.0F, Math.round((c.animationSoundPitch() + pitchDelta) * 10.0F) / 10.0F));
        CrateDefinition updated = new CrateDefinition(c.suitId(), c.displayName(), c.iconName(), c.price(),
            c.duplicateRefundDefault(), c.animationDurationTicks(), c.animationIntervalTicks(), c.animationStyle(),
            c.rollingSlots(), c.prizes(), c.scheduleEnabled(), c.startAtMillis(), c.endAtMillis(), c.archived(),
            c.archivedAtMillis(), c.animationSoundsEnabled(), c.animationTickSound(), c.animationRewardSound(),
            c.animationMissSound(), volume, pitch);
        saveAndApply(player, updated, () -> openAnimationEditor(player, crates.get(suitId)));
    }

    public void openAnnouncementSettings(Player player) {
        if (!plugin.hasAdminPermission(player)) return;
        AnnouncementHolder holder = new AnnouncementHolder();
        Inventory inventory = Bukkit.createInventory(holder, 27,
            Component.text(plugin.text("StyleForge｜造型工坊｜公告整合設定"), NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        holder.inventory = inventory;
        inventory.setItem(10, item(plugin.getConfig().getBoolean("announcements.full-set.broadcast", true) ? Material.LIME_DYE : Material.GRAY_DYE,
            "全服完整套裝公告：" + (plugin.getConfig().getBoolean("announcements.full-set.broadcast", true) ? "啟用" : "停用"), List.of("點擊切換")));
        inventory.setItem(12, item(plugin.getConfig().getBoolean("announcements.full-set.webhook.enabled", false) ? Material.LIME_DYE : Material.GRAY_DYE,
            "Discord Webhook：" + (plugin.getConfig().getBoolean("announcements.full-set.webhook.enabled", false) ? "啟用" : "停用"), List.of("透過 config.yml 的 Webhook URL 發送通知")));
        inventory.setItem(14, item(Material.PAPER, "設定 Discord Webhook URL", List.of(
            plugin.getConfig().getString("announcements.full-set.webhook.url", "未設定"), "點擊後輸入 Webhook URL")));
        inventory.setItem(16, item(Material.WRITABLE_BOOK, "編輯全服公告文字", List.of("可使用 {player} 與 {suit}")));
        inventory.setItem(20, item(Material.WRITABLE_BOOK, "編輯 Webhook 公告文字", List.of("可使用 {player} 與 {suit}")));
        inventory.setItem(26, item(Material.ARROW, "返回管理中心", List.of()));
        player.openInventory(inventory);
    }

    private void requestTextInput(Player player, TextInputKind kind) {
        requestTextInput(player, kind, null);
    }

    private void requestTextInput(Player player, TextInputKind kind, String suitId) {
        pendingTextInputs.put(player.getUniqueId(), new PendingTextInput(kind, suitId));
        player.closeInventory();
        String prompt = switch (kind) {
            case WEBHOOK_URL -> "輸入 Discord Webhook URL。";
            case BROADCAST_MESSAGE -> "輸入全服公告文字，可使用 {player} 與 {suit}。";
            case WEBHOOK_MESSAGE -> "輸入 Discord Webhook 公告文字，可使用 {player} 與 {suit}。";
            case CRATE_NAME -> "輸入新的抽獎箱名稱，可使用繁體中文。";
        };
        player.sendMessage(Component.text(plugin.text(prompt + " 輸入 cancel 取消。"), NamedTextColor.YELLOW));
    }

    private void saveGlobalSetting(Player player, String path, Object value) {
        plugin.getConfig().set(path, value);
        try {
            plugin.saveConfig();
            player.sendMessage(Component.text(plugin.text("已保存設定：") + path, NamedTextColor.GREEN));
            openAnnouncementSettings(player);
        } catch (Exception ex) {
            plugin.getLogger().log(Level.SEVERE, "Could not save announcement setting " + path, ex);
            player.sendMessage(Component.text(plugin.text("設定保存失敗，請檢查控制台。"), NamedTextColor.RED));
        }
    }

    public void openHistoryAdminEntry(Player player, String suitId) {
        openHistory(player, 0);
    }

    private void openPrizeEditor(Player player, String suitId, String prizeId) {
        CrateDefinition crate = crates.get(suitId);
        if (crate == null) return;
        CratePrize prize = crate.prizes().stream().filter(p -> p.id().equals(prizeId)).findFirst().orElse(null);
        if (prize == null) return;
        PrizeEditorHolder holder = new PrizeEditorHolder(suitId, prizeId);
        Inventory inventory = Bukkit.createInventory(holder, 27,
            Component.text(plugin.text("獎品設定｜") + prize.displayName(), NamedTextColor.DARK_RED, TextDecoration.BOLD));
        holder.inventory = inventory;
        inventory.setItem(4, prizeDisplay(prize));
        inventory.setItem(10, item(Material.REDSTONE, "機率 -10%", List.of("目前：" + formatProbability(prize.probability()) + "%")));
        inventory.setItem(11, item(Material.REDSTONE_TORCH, "機率 -1%", List.of("目前：" + formatProbability(prize.probability()) + "%")));
        inventory.setItem(13, item(Material.PAPER, "目前機率：" + formatProbability(prize.probability()) + "%", List.of("使用左右按鈕調整")));
        inventory.setItem(15, item(Material.GOLD_NUGGET, "機率 +1%", List.of("銘謝惠顧機率會自動扣除")));
        inventory.setItem(16, item(Material.GOLD_INGOT, "機率 +10%", List.of("銘謝惠顧機率會自動扣除")));
        if (prize.type() == CratePrize.Type.ACCESSORY) {
            double refund = prize.duplicateRefund() >= 0 ? prize.duplicateRefund() : crate.duplicateRefundDefault();
            inventory.setItem(19, item(Material.REDSTONE, "重複退款 -10", List.of("目前：" + economy.format(refund))));
            inventory.setItem(20, item(Material.REDSTONE_TORCH, "重複退款 -1", List.of("目前：" + economy.format(refund))));
            inventory.setItem(22, item(Material.GOLD_INGOT, "退款金額：" + economy.format(refund), List.of("僅抽到已擁有的配件時返還")));
            inventory.setItem(24, item(Material.GOLD_NUGGET, "重複退款 +1", List.of("目前：" + economy.format(refund))));
            inventory.setItem(25, item(Material.GOLD_INGOT, "重複退款 +10", List.of("目前：" + economy.format(refund))));
        } else {
            inventory.setItem(22, item(Material.BARRIER, "此獎品不使用重複退款", List.of("配件獎品才會使用重複配件退款")));
        }
        inventory.setItem(18, item(Material.ARROW, "返回管理面板", List.of("返回商城管理")));
        inventory.setItem(26, item(Material.TNT, "刪除此獎品", List.of("刪除後機率會退回銘謝惠顧")));
        player.openInventory(inventory);
    }

    private void openAnimationEditor(Player player, CrateDefinition crate) {
        AnimationEditorHolder holder = new AnimationEditorHolder(crate.suitId());
        Inventory inventory = Bukkit.createInventory(holder, 45,
            Component.text(plugin.text("抽獎動畫與音效｜") + crate.displayName(), NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        holder.inventory = inventory;

        inventory.setItem(10, item(Material.REDSTONE, "動畫長度 -10 ticks", List.of("目前：" + crate.animationDurationTicks())));
        inventory.setItem(11, item(Material.REDSTONE_TORCH, "動畫長度 -1 tick", List.of("目前：" + crate.animationDurationTicks())));
        inventory.setItem(13, item(Material.CLOCK, "動畫長度：" + crate.animationDurationTicks() + " ticks", List.of("範圍：8 至 400 ticks")));
        inventory.setItem(15, item(Material.GOLD_NUGGET, "動畫長度 +1 tick", List.of("目前：" + crate.animationDurationTicks())));
        inventory.setItem(16, item(Material.GOLD_INGOT, "動畫長度 +10 ticks", List.of("目前：" + crate.animationDurationTicks())));
        inventory.setItem(19, item(Material.REDSTONE_TORCH, "播放間隔 -1 tick", List.of("目前：" + crate.animationIntervalTicks())));
        inventory.setItem(22, item(Material.REPEATER, "播放間隔：" + crate.animationIntervalTicks() + " ticks", List.of("範圍：1 至 20 ticks")));
        inventory.setItem(25, item(Material.GOLD_NUGGET, "播放間隔 +1 tick", List.of("目前：" + crate.animationIntervalTicks())));
        inventory.setItem(20, item(Material.PAINTING, "切換動畫樣式", List.of("目前：" + crate.animationStyle(), "CLASSIC → CASCADE → PULSE")));

        inventory.setItem(28, item(crate.animationSoundsEnabled() ? Material.LIME_DYE : Material.GRAY_DYE,
            "動畫音效：" + (crate.animationSoundsEnabled() ? "啟用" : "停用"), List.of("點擊切換")));
        inventory.setItem(29, item(Material.NOTE_BLOCK, "輪播音效", List.of(crate.animationTickSound(), "點擊切換下一種音效")));
        inventory.setItem(30, item(Material.NETHER_STAR, "中獎音效", List.of(crate.animationRewardSound(), "點擊切換下一種音效")));
        inventory.setItem(31, item(Material.BARRIER, "銘謝惠顧音效", List.of(crate.animationMissSound(), "點擊切換下一種音效")));
        inventory.setItem(32, item(Material.REDSTONE, "音量 -0.1", List.of("目前：" + String.format(Locale.ROOT, "%.1f", crate.animationSoundVolume()))));
        inventory.setItem(33, item(Material.JUKEBOX, "音效音量", List.of(String.format(Locale.ROOT, "%.1f", crate.animationSoundVolume()), "範圍：0.0 至 2.0")));
        inventory.setItem(34, item(Material.GOLD_NUGGET, "音量 +0.1", List.of("目前：" + String.format(Locale.ROOT, "%.1f", crate.animationSoundVolume()))));
        inventory.setItem(35, item(Material.REDSTONE_TORCH, "音調 -0.1", List.of("目前：" + String.format(Locale.ROOT, "%.1f", crate.animationSoundPitch()))));
        inventory.setItem(36, item(Material.AMETHYST_SHARD, "音效音調", List.of(String.format(Locale.ROOT, "%.1f", crate.animationSoundPitch()), "範圍：0.1 至 2.0")));
        inventory.setItem(37, item(Material.GOLD_INGOT, "音調 +0.1", List.of("目前：" + String.format(Locale.ROOT, "%.1f", crate.animationSoundPitch()))));
        inventory.setItem(44, item(Material.ARROW, "返回管理面板", List.of("返回商城管理")));
        player.openInventory(inventory);
    }

    private void adjustProbability(Player player, String suitId, String prizeId, double delta) {
        CrateDefinition crate = crates.get(suitId);
        if (crate == null) return;
        List<CratePrize> updated = new ArrayList<>(crate.prizes());
        int targetIndex = -1, fallbackIndex = -1;
        for (int i = 0; i < updated.size(); i++) {
            CratePrize p = updated.get(i);
            if (p.id().equals(prizeId)) targetIndex = i;
            if (p.type() == CratePrize.Type.NOTHING && fallbackIndex < 0) fallbackIndex = i;
        }
        if (targetIndex < 0 || fallbackIndex < 0 || targetIndex == fallbackIndex) return;
        CratePrize target = updated.get(targetIndex), fallback = updated.get(fallbackIndex);
        double nextTarget = Math.round((target.probability() + delta) * 100.0) / 100.0;
        double nextFallback = Math.round((fallback.probability() - delta) * 100.0) / 100.0;
        if (nextTarget < 0 || nextFallback < 0 || nextTarget > 100) {
            player.sendMessage(Component.text(plugin.text("銘謝惠顧的剩餘機率不足，或獎品機率不能低於 0%。"), NamedTextColor.RED));
            return;
        }
        updated.set(targetIndex, copyPrize(target, nextTarget));
        updated.set(fallbackIndex, copyPrize(fallback, nextFallback));
        saveAndApply(player, copyCrate(crate, updated), () -> openPrizeEditor(player, suitId, prizeId));
    }

    private void adjustRefund(Player player, String suitId, String prizeId, double delta) {
        CrateDefinition crate = crates.get(suitId);
        if (crate == null) return;
        List<CratePrize> updated = new ArrayList<>(crate.prizes());
        for (int i = 0; i < updated.size(); i++) {
            CratePrize p = updated.get(i);
            if (!p.id().equals(prizeId) || p.type() != CratePrize.Type.ACCESSORY) continue;
            double current = p.duplicateRefund() >= 0 ? p.duplicateRefund() : crate.duplicateRefundDefault();
            double next = Math.max(0, Math.round((current + delta) * 100.0) / 100.0);
            updated.set(i, new CratePrize(p.id(), p.type(), p.displayName(), p.icon(), p.probability(), p.accessoryId(), p.amount(), next, p.rewardItem()));
            saveAndApply(player, copyCrate(crate, updated), () -> openPrizeEditor(player, suitId, prizeId));
            return;
        }
    }

    private void deletePrize(Player player, String suitId, String prizeId) {
        CrateDefinition crate = crates.get(suitId);
        if (crate == null) return;
        CratePrize target = crate.prizes().stream().filter(p -> p.id().equals(prizeId)).findFirst().orElse(null);
        if (target == null) return;
        if (target.type() == CratePrize.Type.NOTHING) {
            player.sendMessage(Component.text(plugin.text("銘謝惠顧是機率平衡項目，不能刪除。"), NamedTextColor.RED));
            return;
        }
        List<CratePrize> updated = new ArrayList<>(crate.prizes());
        updated.removeIf(p -> p.id().equals(prizeId));
        int fallback = -1;
        for (int i = 0; i < updated.size(); i++) if (updated.get(i).type() == CratePrize.Type.NOTHING) { fallback = i; break; }
        if (fallback < 0) return;
        CratePrize nothing = updated.get(fallback);
        updated.set(fallback, copyPrize(nothing, nothing.probability() + target.probability()));
        saveAndApply(player, copyCrate(crate, updated), () -> openCrateAdminInventory(player, crates.get(suitId)));
        player.sendMessage(Component.text(plugin.text("已刪除獎品：") + target.displayName(), NamedTextColor.YELLOW));
    }

    private void adjustPrice(Player player, String suitId, double delta) {
        CrateDefinition c = crates.get(suitId);
        if (c == null) return;
        double next = Math.max(0, Math.round((c.price() + delta) * 100.0) / 100.0);
        CrateDefinition replacement = new CrateDefinition(c.suitId(), c.displayName(), c.iconName(), next,
            c.duplicateRefundDefault(), c.animationDurationTicks(), c.animationIntervalTicks(), c.animationStyle(), c.rollingSlots(), c.prizes(),
            c.scheduleEnabled(), c.startAtMillis(), c.endAtMillis(), c.archived(), c.archivedAtMillis(),
            c.animationSoundsEnabled(), c.animationTickSound(), c.animationRewardSound(), c.animationMissSound(), c.animationSoundVolume(), c.animationSoundPitch());
        saveAndApply(player, replacement, () -> openCrateAdminInventory(player, crates.get(suitId)));
    }

    private void adjustAnimation(Player player, String suitId, int durationDelta, int intervalDelta, boolean cycleStyle) {
        CrateDefinition c = crates.get(suitId);
        if (c == null) return;
        int duration = Math.max(8, Math.min(400, c.animationDurationTicks() + durationDelta));
        int interval = Math.max(1, Math.min(20, c.animationIntervalTicks() + intervalDelta));
        String style = c.animationStyle();
        if (cycleStyle) style = switch (style) { case "CLASSIC" -> "CASCADE"; case "CASCADE" -> "PULSE"; default -> "CLASSIC"; };
        CrateDefinition replacement = new CrateDefinition(c.suitId(), c.displayName(), c.iconName(), c.price(),
            c.duplicateRefundDefault(), duration, interval, style, c.rollingSlots(), c.prizes(),
            c.scheduleEnabled(), c.startAtMillis(), c.endAtMillis(), c.archived(), c.archivedAtMillis(),
            c.animationSoundsEnabled(), c.animationTickSound(), c.animationRewardSound(), c.animationMissSound(), c.animationSoundVolume(), c.animationSoundPitch());
        saveAndApply(player, replacement, () -> openAnimationEditor(player, crates.get(suitId)));
    }

    private void saveAndApply(Player player, CrateDefinition replacement, Runnable reopen) {
        if (saveCrate(replacement)) {
            crates.put(replacement.suitId(), replacement);
            reopen.run();
        } else player.sendMessage(Component.text(plugin.text("儲存失敗，設定未套用。"), NamedTextColor.RED));
    }

    private void addItemPrize(Player player, String suitId, ItemStack item) {
        CrateDefinition crate = crates.get(suitId);
        if (crate == null || item == null || item.getType().isAir()) return;
        if (crate.prizes().size() >= ADMIN_PRIZE_SLOTS.length) {
            player.sendMessage(Component.text(plugin.text("獎池已達 GUI 可管理的獎品上限。"), NamedTextColor.RED));
            return;
        }
        List<CratePrize> updated = new ArrayList<>(crate.prizes());
        int fallbackIndex = -1;
        for (int i = 0; i < updated.size(); i++) if (updated.get(i).type() == CratePrize.Type.NOTHING) { fallbackIndex = i; break; }
        if (fallbackIndex < 0) return;
        CratePrize fallback = updated.get(fallbackIndex);
        double chance = Math.min(1.0, fallback.probability());
        if (chance <= 0) {
            player.sendMessage(Component.text(plugin.text("銘謝惠顧機率已是 0%，請先降低其他獎品機率。"), NamedTextColor.RED));
            return;
        }
        String baseId = "item_" + item.getType().name().toLowerCase(Locale.ROOT);
        String id = baseId; int suffix = 2; boolean duplicateId = true;
        while (duplicateId) {
            duplicateId = false;
            for (CratePrize existing : updated) if (existing.id().equalsIgnoreCase(id)) { duplicateId = true; id = baseId + "_" + suffix++; break; }
        }
        ItemStack reward = item.clone();
        String displayName = reward.hasItemMeta() && reward.getItemMeta().hasDisplayName()
            ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(reward.getItemMeta().displayName()) : "";
        CratePrize added = new CratePrize(id, CratePrize.Type.ITEM, displayName, reward.getType(), chance, "", 0, -1, reward);
        updated.add(added);
        updated.set(fallbackIndex, copyPrize(fallback, fallback.probability() - chance));
        CrateDefinition replacement = copyCrate(crate, updated);
        if (saveCrate(replacement)) {
            crates.put(suitId, replacement);
            player.sendMessage(Component.text(plugin.text("已新增獎品："), NamedTextColor.GREEN)
                .append(prizeDisplayName(added, reward).color(NamedTextColor.GREEN))
                .append(Component.text(plugin.text("，機率 ") + formatProbability(chance) + "%。", NamedTextColor.GREEN)));
            openCrateAdminInventory(player, replacement);
        } else player.sendMessage(Component.text(plugin.text("新增獎品失敗：無法儲存設定檔，背包原物品不會消耗。"), NamedTextColor.RED));
    }

    private void openItemPrizeSelector(Player player, String suitId) {
        if (!crates.containsKey(suitId)) return;
        ItemPrizeSelectorHolder holder = new ItemPrizeSelectorHolder(suitId);
        Inventory inventory = Bukkit.createInventory(holder, 27,
            Component.text(plugin.text("選擇要加入獎池的物品"), NamedTextColor.DARK_GREEN, TextDecoration.BOLD));
        holder.inventory = inventory;
        inventory.setItem(13, item(Material.HOPPER, "從下方背包選擇物品", List.of(
            "點擊下方玩家背包中的任意物品即可新增",
            "保留原物品，不會從背包扣除",
            "支援自訂名稱、附魔、Lore 及整疊數量")));
        inventory.setItem(22, item(Material.ARROW, "返回抽獎箱管理", List.of()));
        player.openInventory(inventory);
    }

    private void renameCrate(Player player, String suitId, String name) {
        CrateDefinition crate = crates.get(suitId);
        if (crate == null) return;
        CrateDefinition renamed = new CrateDefinition(crate.suitId(), name, crate.iconName(), crate.price(),
            crate.duplicateRefundDefault(), crate.animationDurationTicks(), crate.animationIntervalTicks(),
            crate.animationStyle(), crate.rollingSlots(), crate.prizes(), crate.scheduleEnabled(),
            crate.startAtMillis(), crate.endAtMillis(), crate.archived(), crate.archivedAtMillis(),
            crate.animationSoundsEnabled(), crate.animationTickSound(), crate.animationRewardSound(),
            crate.animationMissSound(), crate.animationSoundVolume(), crate.animationSoundPitch());
        if (saveCrate(renamed)) {
            crates.put(suitId, renamed);
            player.sendMessage(Component.text(plugin.text("抽獎箱名稱已更新：") + name, NamedTextColor.GREEN));
            openCrateAdminInventory(player, renamed);
        } else player.sendMessage(Component.text(plugin.text("抽獎箱名稱儲存失敗。"), NamedTextColor.RED));
    }

    private CratePrize copyPrize(CratePrize p, double probability) {
        return new CratePrize(p.id(), p.type(), p.displayName(), p.icon(), probability, p.accessoryId(), p.amount(), p.duplicateRefund(), p.rewardItem() == null ? null : p.rewardItem().clone());
    }

    private CrateDefinition copyCrate(CrateDefinition c, List<CratePrize> prizes) {
        return new CrateDefinition(c.suitId(), c.displayName(), c.iconName(), c.price(), c.duplicateRefundDefault(),
            c.animationDurationTicks(), c.animationIntervalTicks(), c.animationStyle(), c.rollingSlots(), List.copyOf(prizes),
            c.scheduleEnabled(), c.startAtMillis(), c.endAtMillis(), c.archived(), c.archivedAtMillis(),
            c.animationSoundsEnabled(), c.animationTickSound(), c.animationRewardSound(), c.animationMissSound(), c.animationSoundVolume(), c.animationSoundPitch());
    }

    private boolean saveCrate(CrateDefinition crate) {
        File file = new File(shopFolder, crate.suitId() + ".yml");
        FileConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        yaml.set("crate.suit-id", crate.suitId());
        yaml.set("crate.enabled", true);
        yaml.set("crate.display-name", crate.displayName());
        yaml.set("crate.icon", crate.iconName());
        yaml.set("crate.duplicate-refund-default", crate.duplicateRefundDefault());
        yaml.set("crate.price", crate.price());
        yaml.set("crate.schedule.enabled", crate.scheduleEnabled());
        yaml.set("crate.schedule.start-at", crate.startAtMillis());
        yaml.set("crate.schedule.end-at", crate.endAtMillis());
        yaml.set("crate.archived", crate.archived());
        yaml.set("crate.archived-at", crate.archivedAtMillis());
        yaml.set("crate.animation.sounds.enabled", crate.animationSoundsEnabled());
        yaml.set("crate.animation.sounds.tick", crate.animationTickSound());
        yaml.set("crate.animation.sounds.reward", crate.animationRewardSound());
        yaml.set("crate.animation.sounds.miss", crate.animationMissSound());
        yaml.set("crate.animation.sounds.volume", crate.animationSoundVolume());
        yaml.set("crate.animation.sounds.pitch", crate.animationSoundPitch());
        yaml.set("crate.animation.duration-ticks", crate.animationDurationTicks());
        yaml.set("crate.animation.frame-interval-ticks", crate.animationIntervalTicks());
        yaml.set("crate.animation.style", crate.animationStyle());
        yaml.set("crate.animation.rolling-slots", crate.rollingSlots());
        List<Map<String, Object>> loot = new ArrayList<>();
        for (CratePrize p : crate.prizes()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", p.id()); entry.put("type", p.type().name()); entry.put("display-name", p.displayName());
            entry.put("icon", p.icon().name()); entry.put("probability", p.probability());
            if (p.type() == CratePrize.Type.ACCESSORY) { entry.put("accessory", p.accessoryId()); if (p.duplicateRefund() >= 0) entry.put("duplicate-refund", p.duplicateRefund()); }
            else if (p.type() == CratePrize.Type.ITEM && p.rewardItem() != null) entry.put("item", p.rewardItem().serialize());
            else if (p.type() == CratePrize.Type.MONEY) entry.put("amount", p.amount());
            loot.add(entry);
        }
        yaml.set("crate.loot", loot);
        try { yaml.save(file); return true; }
        catch (IOException ex) { plugin.getLogger().log(Level.SEVERE, "Could not save crate " + crate.suitId(), ex); return false; }
    }

    private void startRoll(Player player, CrateDefinition crate, Inventory inventory) {
        CrateDefinition current = crates.get(crate.suitId());
        if (current == null || current.archived() || !current.isAvailableAt(System.currentTimeMillis())) {
            player.sendMessage(Component.text(plugin.text("此禮包已不在開放期間，無法購買。"), NamedTextColor.RED));
            player.closeInventory();
            return;
        }
        if (activeRolls.containsKey(player.getUniqueId())) {
            player.sendMessage(Component.text(plugin.text("你已有一場抽獎正在進行。"), NamedTextColor.RED));
            return;
        }
        if (!economy.isAvailable()) {
            player.sendMessage(Component.text(plugin.text("商城需要 Vault 及已啟用的經濟插件。"), NamedTextColor.RED));
            return;
        }
        if (!economy.withdraw(player, crate.price())) {
            player.sendMessage(Component.text(plugin.text("餘額不足或付款失敗。價格：") + economy.format(crate.price()), NamedTextColor.RED));
            return;
        }
        CratePrize outcome = choose(crate.prizes());
        RollSession session = new RollSession(player.getUniqueId(), crate, outcome, inventory);
        activeRolls.put(player.getUniqueId(), session);
        inventory.clear();
        inventory.setItem(4, item(Material.CHEST, "抽獎中……", List.of("請勿關閉視窗")));
        session.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> animate(session), 0L,
            crate.animationIntervalTicks());
    }

    private CratePrize choose(List<CratePrize> prizes) {
        double pick = random.nextDouble() * 100.0;
        for (CratePrize prize : prizes) {
            pick -= prize.probability();
            if (pick < 0) return prize;
        }
        return prizes.get(prizes.size() - 1);
    }

    private void animate(RollSession session) {
        if (session.finished) return;
        session.elapsed += session.crate.animationIntervalTicks();
        Player rollingPlayer = Bukkit.getPlayer(session.playerId);
        if (rollingPlayer != null && session.crate.animationSoundsEnabled()) {
            playCrateSound(rollingPlayer, session.crate, session.crate.animationTickSound());
        }
        List<Integer> slots = session.crate.rollingSlots();
        String style = session.crate.animationStyle();
        if ("CASCADE".equals(style) && !slots.isEmpty()) {
            for (int slot : slots) session.inventory.setItem(slot, null);
            int index = (session.elapsed / session.crate.animationIntervalTicks()) % slots.size();
            CratePrize preview = choose(session.crate.prizes());
            session.inventory.setItem(slots.get(index), prizeAnimationDisplay(preview, null));
        } else {
            for (int slot : slots) {
                CratePrize preview = choose(session.crate.prizes());
                Material icon = null;
                if ("PULSE".equals(style) && session.elapsed % (session.crate.animationIntervalTicks() * 2) == 0) icon = Material.GLOWSTONE;
                session.inventory.setItem(slot, prizeAnimationDisplay(preview, icon));
            }
        }
        session.inventory.setItem(4, item(Material.CHEST, "正在開啟 " + session.crate.displayName(),
            List.of("動畫樣式：" + style, "動畫進度：" + Math.min(100, session.elapsed * 100 / session.crate.animationDurationTicks()) + "%")));
        if (session.elapsed >= session.crate.animationDurationTicks()) finish(session, true);
    }

    private void finish(RollSession session, boolean showMessage) {
        if (session.finished) return;
        session.finished = true;
        if (session.task != null) session.task.cancel();
        activeRolls.remove(session.playerId);
        Player player = Bukkit.getPlayer(session.playerId);
        CratePrize prize = session.outcome;
        String message;
        if (prize.type() == CratePrize.Type.NOTHING) {
            message = "銘謝惠顧！下次好運。";
            session.inventory.setItem(13, item(Material.PAPER, "銘謝惠顧", List.of("感謝參與抽獎")));
        } else if (prize.type() == CratePrize.Type.MONEY) {
            boolean deposited = economy.deposit(Bukkit.getOfflinePlayer(session.playerId), prize.amount());
            message = deposited ? "抽中金錢獎勵：" + economy.format(prize.amount())
                : "金錢獎勵入帳失敗，請聯絡管理員並提供玩家 UUID：" + session.playerId;
            session.inventory.setItem(13, item(Material.GOLD_INGOT, prize.displayName(), List.of(message)));
            if (!deposited) plugin.getLogger().severe("Failed to deposit crate money prize for " + session.playerId + ": " + prize.amount());
        } else if (prize.type() == CratePrize.Type.ITEM) {
            if (player != null && player.isOnline()) {
                ItemStack reward = prize.rewardItem() == null ? new ItemStack(prize.icon()) : prize.rewardItem().clone();
                Map<Integer, ItemStack> leftovers = player.getInventory().addItem(reward);
                if (!leftovers.isEmpty()) leftovers.values().forEach(stack -> player.getWorld().dropItemNaturally(player.getLocation(), stack));
                message = "抽中物品：" + (prize.displayName() == null || prize.displayName().isBlank() ? prize.id() : prize.displayName());
                session.inventory.setItem(13, prizeOutcomeDisplay(prize));
            } else {
                boolean refunded = economy.deposit(Bukkit.getOfflinePlayer(session.playerId), session.crate.price());
                message = "玩家在物品獎勵發放前離線，已嘗試退還抽獎費用。";
                session.inventory.setItem(13, item(Material.BARRIER, "抽獎已退款", List.of(message)));
                if (!refunded) plugin.getLogger().severe("Could not refund interrupted item prize roll for " + session.playerId);
            }
        } else {
            String fullId = session.crate.suitId() + ":" + prize.accessoryId();
            if (collections.owns(session.playerId, fullId)) {
                double refund = prize.duplicateRefund() >= 0 ? prize.duplicateRefund() : session.crate.duplicateRefundDefault();
                boolean deposited = economy.deposit(Bukkit.getOfflinePlayer(session.playerId), refund);
                message = deposited ? "抽到重複配件，已返還 " + economy.format(refund)
                    : "重複配件退款入帳失敗，請聯絡管理員：" + session.playerId;
                session.inventory.setItem(13, item(Material.GOLD_INGOT, "重複配件", List.of(message)));
                if (!deposited) plugin.getLogger().severe("Failed duplicate refund for " + session.playerId + ": " + refund);
            } else {
                boolean hadCompleteSuit = hasCompleteSuit(session.playerId, session.crate.suitId());
                boolean granted = collections.grant(session.playerId, fullId);
                if (granted) {
                    AccessoryDefinition definition = models.getAccessory(fullId);
                    message = "恭喜獲得：" + (definition == null ? prize.displayName() : definition.displayName());
                    session.inventory.setItem(13, item(prize.icon(), message, List.of(fullId)));
                    if (showMessage && !hadCompleteSuit && hasCompleteSuit(session.playerId, session.crate.suitId())) {
                        SuitDefinition completedSuit = models.getSuit(session.crate.suitId());
                        String playerName = player != null ? player.getName() : Bukkit.getOfflinePlayer(session.playerId).getName();
                        if (completedSuit != null) plugin.getAnnouncementManager().announceFullSet(playerName, completedSuit);
                    }
                } else {
                    boolean refunded = economy.deposit(Bukkit.getOfflinePlayer(session.playerId), session.crate.price());
                    message = "獎勵資料無效，已嘗試退還抽獎費用。";
                    session.inventory.setItem(13, item(Material.BARRIER, "獎勵發放失敗", List.of(message)));
                    plugin.getLogger().severe("Could not grant crate accessory " + fullId + " to " + session.playerId + "; refund=" + refunded);
                }
            }
        }
        if (showMessage && player != null && player.isOnline()) {
            if (session.crate.animationSoundsEnabled()) {
                String sound = prize.type() == CratePrize.Type.NOTHING
                    ? session.crate.animationMissSound() : session.crate.animationRewardSound();
                playCrateSound(player, session.crate, sound);
            }
            if (prize.type() == CratePrize.Type.ITEM && (prize.displayName() == null || prize.displayName().isBlank())) {
                ItemStack item = prize.rewardItem() == null ? new ItemStack(prize.icon()) : prize.rewardItem();
                player.sendMessage(Component.text(plugin.text("[StyleForge] 抽中物品："), NamedTextColor.GOLD)
                    .append(prizeDisplayName(prize, item).color(NamedTextColor.GOLD)));
            } else {
                player.sendMessage(Component.text(plugin.text("[StyleForge] " + message), NamedTextColor.GOLD));
            }
            player.playSound(player.getLocation(), org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8F, 1.1F);
        }
        writeTransaction(session, message);
        if (player != null && player.isOnline()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory() == session.inventory) player.closeInventory();
            }, 40L);
        }
    }

    private boolean hasCompleteSuit(UUID playerId, String suitId) {
        SuitDefinition suit = models.getSuit(suitId);
        if (suit == null || suit.accessories().isEmpty()) return false;
        for (AccessoryDefinition accessory : suit.accessories()) {
            if (!collections.owns(playerId, accessory.fullId())) return false;
        }
        return true;
    }

    private void playCrateSound(Player player, CrateDefinition crate, String sound) {
        if (sound == null || sound.isBlank()) return;
        try {
            player.playSound(player.getLocation(), sound, SoundCategory.MASTER,
                crate.animationSoundVolume(), crate.animationSoundPitch());
        } catch (IllegalArgumentException ex) {
            plugin.getLogger().warning("Invalid crate animation sound '" + sound + "' in " + crate.suitId() + ".yml");
        }
    }

    private void writeTransaction(RollSession session, String result) {
        if (!plugin.getConfig().getBoolean("shop.transaction-log", true)) return;
        FileConfiguration log = YamlConfiguration.loadConfiguration(transactionFile);
        String key = Long.toString(System.currentTimeMillis()) + "-" + session.playerId.toString().substring(0, 8);
        log.set("transactions." + key + ".player", session.playerId.toString());
        log.set("transactions." + key + ".suit", session.crate.suitId());
        log.set("transactions." + key + ".price", session.crate.price());
        log.set("transactions." + key + ".prize", session.outcome.id());
        log.set("transactions." + key + ".type", session.outcome.type().name());
        log.set("transactions." + key + ".result", result);
        try { log.save(transactionFile); }
        catch (IOException ex) { plugin.getLogger().log(Level.SEVERE, "Could not write shop transaction log", ex); }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (!(holder instanceof ShopHolder) && !(holder instanceof CrateHolder) && !(holder instanceof AdminCrateHolder)
            && !(holder instanceof AdminDashboardHolder) && !(holder instanceof PrizeEditorHolder) && !(holder instanceof AnimationEditorHolder)
            && !(holder instanceof ScheduleEditorHolder) && !(holder instanceof HistoryHolder)
            && !(holder instanceof HistoryDetailHolder) && !(holder instanceof AnnouncementHolder)
            && !(holder instanceof ItemPrizeSelectorHolder) && !(holder instanceof PlayerAdminListHolder)
            && !(holder instanceof PlayerManageHolder) && !(holder instanceof PlayerWearPartsHolder)
            && !(holder instanceof PlayerWearAccessoriesHolder) && !(holder instanceof PlayerOwnedAccessoriesHolder)
            && !(holder instanceof PlayerAddAccessoriesHolder) && !(holder instanceof PlayerRemoveConfirmHolder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (holder instanceof ItemPrizeSelectorHolder selector) {
            if (event.getClickedInventory() == event.getView().getTopInventory()) {
                if (event.getRawSlot() == 22) {
                    CrateDefinition current = crates.get(selector.suitId);
                    if (current != null) openCrateAdminInventory(player, current);
                }
                return;
            }
            if (event.getClickedInventory() == event.getView().getBottomInventory()) {
                ItemStack selected = event.getCurrentItem();
                if (selected != null && !selected.getType().isAir()) addItemPrize(player, selector.suitId, selected.clone());
            }
            return;
        }
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;
        if (holder instanceof AdminDashboardHolder dashboard) {
            int slot = event.getRawSlot();
            if (slot == 45) { openHistory(player, 0); return; }
            if (slot == 46) { openAnnouncementSettings(player); return; }
            if (slot == 47) { openShop(player); return; }
            if (slot == 48 && dashboard.page > 0) { openAdminDashboard(player, dashboard.page - 1); return; }
            if (slot == 49) {
                plugin.reloadAll();
                player.sendMessage(Component.text(plugin.text("StyleForge 設定已重新載入。"), NamedTextColor.GREEN));
                openAdminDashboard(player, dashboard.page);
                return;
            }
            if (slot == 50) { openAdminDashboard(player, dashboard.page + 1); return; }
            if (slot == 51) { openPlayerAdminList(player, 0); return; }
            if (slot == 53) { player.closeInventory(); return; }
            String suitId = dashboard.suits.get(slot);
            if (suitId != null) openCrateAdmin(player, suitId);
        } else if (holder instanceof PlayerAdminListHolder playerList) {
            int slot = event.getRawSlot();
            if (slot == 45 && playerList.page > 0) { openPlayerAdminList(player, playerList.page - 1); return; }
            if (slot == 49) { openAdminDashboard(player); return; }
            if (slot == 50) { openPlayerAdminList(player, playerList.page + 1); return; }
            if (slot == 53) { player.closeInventory(); return; }
            UUID targetId = playerList.players.get(slot);
            if (targetId != null) openPlayerManage(player, targetId, playerList.page);
        } else if (holder instanceof PlayerManageHolder manage) {
            switch (event.getRawSlot()) {
                case 11 -> openPlayerWearParts(player, manage.targetId, manage.returnListPage);
                case 15 -> openPlayerOwnedAccessories(player, manage.targetId, 0, manage.returnListPage);
                case 18 -> openPlayerAdminList(player, manage.returnListPage);
                case 26 -> player.closeInventory();
                default -> { }
            }
        } else if (holder instanceof PlayerWearPartsHolder parts) {
            int slot = event.getRawSlot();
            if (slot == 18) { openPlayerManage(player, parts.targetId, parts.returnListPage); return; }
            if (slot == 26) { player.closeInventory(); return; }
            WearablePart part = parts.parts.get(slot);
            if (part != null) openPlayerWearAccessories(player, parts.targetId, part, 0, parts.returnListPage);
        } else if (holder instanceof PlayerWearAccessoriesHolder wear) {
            int slot = event.getRawSlot();
            if (slot == 45) { openPlayerWearParts(player, wear.targetId, wear.returnListPage); return; }
            if (slot == 48 && wear.page > 0) { openPlayerWearAccessories(player, wear.targetId, wear.part, wear.page - 1, wear.returnListPage); return; }
            if (slot == 49) {
                collections.unequip(wear.targetId, wear.part);
                refreshManagedPlayer(wear.targetId);
                openPlayerWearAccessories(player, wear.targetId, wear.part, wear.page, wear.returnListPage);
                return;
            }
            if (slot == 50) { openPlayerWearAccessories(player, wear.targetId, wear.part, wear.page + 1, wear.returnListPage); return; }
            if (slot == 53) { player.closeInventory(); return; }
            String fullId = wear.accessories.get(slot);
            if (fullId != null) {
                if (fullId.equals(collections.equipped(wear.targetId, wear.part))) collections.unequip(wear.targetId, wear.part);
                else collections.equip(wear.targetId, fullId);
                refreshManagedPlayer(wear.targetId);
                openPlayerWearAccessories(player, wear.targetId, wear.part, wear.page, wear.returnListPage);
            }
        } else if (holder instanceof PlayerOwnedAccessoriesHolder owned) {
            int slot = event.getRawSlot();
            if (slot == 45) { openPlayerManage(player, owned.targetId, owned.returnListPage); return; }
            if (slot == 48 && owned.page > 0) { openPlayerOwnedAccessories(player, owned.targetId, owned.page - 1, owned.returnListPage); return; }
            if (slot == 49) { openPlayerAddAccessories(player, owned.targetId, 0, owned.page, owned.returnListPage); return; }
            if (slot == 50) { openPlayerOwnedAccessories(player, owned.targetId, owned.page + 1, owned.returnListPage); return; }
            if (slot == 53) { player.closeInventory(); return; }
            String fullId = owned.accessories.get(slot);
            if (fullId != null) openPlayerRemoveConfirm(player, owned.targetId, fullId, owned.page, owned.returnListPage);
        } else if (holder instanceof PlayerAddAccessoriesHolder add) {
            int slot = event.getRawSlot();
            if (slot == 45) { openPlayerOwnedAccessories(player, add.targetId, add.returnPage, add.returnListPage); return; }
            if (slot == 48 && add.page > 0) { openPlayerAddAccessories(player, add.targetId, add.page - 1, add.returnPage, add.returnListPage); return; }
            if (slot == 50) { openPlayerAddAccessories(player, add.targetId, add.page + 1, add.returnPage, add.returnListPage); return; }
            if (slot == 53) { player.closeInventory(); return; }
            String fullId = add.accessories.get(slot);
            if (fullId != null) {
                if (collections.grant(add.targetId, fullId)) {
                    String accessoryName = accessoryName(fullId);
                    player.sendMessage(Component.text(plugin.text("已將配件加入玩家收藏：") + accessoryName, NamedTextColor.GREEN));
                    Player target = Bukkit.getPlayer(add.targetId);
                    if (target != null) target.sendMessage(Component.text(plugin.text("管理員已將配件加入你的收藏：") + accessoryName, NamedTextColor.GOLD));
                } else player.sendMessage(Component.text(plugin.text("無法新增配件，玩家可能已擁有此配件。"), NamedTextColor.RED));
                openPlayerAddAccessories(player, add.targetId, add.page, add.returnPage, add.returnListPage);
            }
        } else if (holder instanceof PlayerRemoveConfirmHolder remove) {
            int slot = event.getRawSlot();
            if (slot == 11) {
                if (collections.revoke(remove.targetId, remove.fullId)) {
                    String accessoryName = accessoryName(remove.fullId);
                    player.sendMessage(Component.text(plugin.text("已永久刪除玩家配件：") + accessoryName, NamedTextColor.GREEN));
                    Player target = Bukkit.getPlayer(remove.targetId);
                    if (target != null) {
                        refreshManagedPlayer(remove.targetId);
                        target.sendMessage(Component.text(plugin.text("管理員已移除你的配件：") + accessoryName + plugin.text("；若要再次取得，必須重新抽獎。"), NamedTextColor.YELLOW));
                    }
                } else player.sendMessage(Component.text(plugin.text("玩家目前沒有這項配件，未進行變更。"), NamedTextColor.RED));
                openPlayerOwnedAccessories(player, remove.targetId, remove.returnPage, remove.returnListPage);
                return;
            }
            if (slot == 15 || slot == 18) { openPlayerOwnedAccessories(player, remove.targetId, remove.returnPage, remove.returnListPage); return; }
        } else if (holder instanceof ShopHolder shopHolder) {
            if (event.getRawSlot() == 18 && shopHolder.page > 0) {
                openShop(player, shopHolder.page - 1);
                return;
            }
            long visibleCrates = crates.values().stream().filter(crate -> crate.isAvailableAt(System.currentTimeMillis())).count();
            if (event.getRawSlot() == 26 && (shopHolder.page + 1) * 7 < visibleCrates) {
                openShop(player, shopHolder.page + 1);
                return;
            }
            String suitId = shopHolder.suits.get(event.getRawSlot());
            if (suitId != null) openCrate(player, suitId);
        } else if (holder instanceof CrateHolder crateHolder) {
            if (event.getRawSlot() == 45) openShop(player);
            else if (event.getRawSlot() == 49) {
                CrateDefinition crate = crates.get(crateHolder.suitId);
                if (crate != null) startRoll(player, crate, event.getView().getTopInventory());
            } else if (event.getRawSlot() == 53) player.closeInventory();
        } else if (holder instanceof AdminCrateHolder adminHolder) {
            CrateDefinition crate = crates.get(adminHolder.suitId);
            int slot = event.getRawSlot();
            if (slot == 45) { openAdminDashboard(player); return; }
            if (slot == 43) { openHistory(player, 0); return; }
            if (slot == 44) { if (crate != null) openScheduleEditor(player, crate); return; }
            if (slot == 46) { requestTextInput(player, TextInputKind.CRATE_NAME, adminHolder.suitId); return; }
            if (slot == ADMIN_ADD_ITEM_SLOT) { openItemPrizeSelector(player, adminHolder.suitId); return; }
            if (crate == null) return;
            if (slot == 47) { adjustPrice(player, adminHolder.suitId, -10); return; }
            if (slot == 48) { adjustPrice(player, adminHolder.suitId, -1); return; }
            if (slot == 50) { adjustPrice(player, adminHolder.suitId, 1); return; }
            if (slot == 51) { adjustPrice(player, adminHolder.suitId, 10); return; }
            if (slot == 52) { openAnimationEditor(player, crate); return; }
            String prizeId = adminHolder.prizes.get(slot);
            if (prizeId != null) openPrizeEditor(player, adminHolder.suitId, prizeId);
        } else if (holder instanceof PrizeEditorHolder editor) {
            int slot = event.getRawSlot();
            if (slot == 18) { CrateDefinition c = crates.get(editor.suitId); if (c != null) openCrateAdminInventory(player, c); return; }
            if (slot == 26) { deletePrize(player, editor.suitId, editor.prizeId); return; }
            double delta = switch (slot) { case 10 -> -10; case 11 -> -1; case 15 -> 1; case 16 -> 10; default -> 0; };
            if (delta != 0) { adjustProbability(player, editor.suitId, editor.prizeId, delta); return; }
            double refundDelta = switch (slot) { case 19 -> -10; case 20 -> -1; case 24 -> 1; case 25 -> 10; default -> 0; };
            if (refundDelta != 0) adjustRefund(player, editor.suitId, editor.prizeId, refundDelta);
        } else if (holder instanceof AnimationEditorHolder animation) {
            int slot = event.getRawSlot();
            if (slot == 44) { CrateDefinition c = crates.get(animation.suitId); if (c != null) openCrateAdminInventory(player, c); return; }
            switch (slot) {
                case 10 -> adjustAnimation(player, animation.suitId, -10, 0, false);
                case 11 -> adjustAnimation(player, animation.suitId, -1, 0, false);
                case 15 -> adjustAnimation(player, animation.suitId, 1, 0, false);
                case 16 -> adjustAnimation(player, animation.suitId, 10, 0, false);
                case 19 -> adjustAnimation(player, animation.suitId, 0, -1, false);
                case 25 -> adjustAnimation(player, animation.suitId, 0, 1, false);
                case 20 -> adjustAnimation(player, animation.suitId, 0, 0, true);
                case 28 -> toggleAnimationSounds(player, animation.suitId);
                case 29 -> cycleAnimationSound(player, animation.suitId, SoundTarget.TICK);
                case 30 -> cycleAnimationSound(player, animation.suitId, SoundTarget.REWARD);
                case 31 -> cycleAnimationSound(player, animation.suitId, SoundTarget.MISS);
                case 32 -> adjustAnimationSound(player, animation.suitId, -0.1F, 0.0F);
                case 34 -> adjustAnimationSound(player, animation.suitId, 0.1F, 0.0F);
                case 35 -> adjustAnimationSound(player, animation.suitId, 0.0F, -0.1F);
                case 37 -> adjustAnimationSound(player, animation.suitId, 0.0F, 0.1F);
                default -> { }
            }
        } else if (holder instanceof ScheduleEditorHolder schedule) {
            CrateDefinition crate = crates.get(schedule.suitId);
            if (crate == null) return;
            long start = crate.startAtMillis();
            long end = crate.endAtMillis();
            boolean enabled = crate.scheduleEnabled();
            long day = 86_400_000L;
            switch (event.getRawSlot()) {
                case 10 -> updateSchedule(player, schedule.suitId, !enabled, start, end);
                case 11 -> requestScheduleInput(player, schedule.suitId, ScheduleInput.Target.START);
                case 12 -> updateSchedule(player, schedule.suitId, true, System.currentTimeMillis(), end);
                case 13 -> updateSchedule(player, schedule.suitId, true, start > 0 ? start - day : System.currentTimeMillis() - day, end);
                case 14 -> updateSchedule(player, schedule.suitId, true, start > 0 ? start + day : System.currentTimeMillis() + day, end);
                case 15 -> requestScheduleInput(player, schedule.suitId, ScheduleInput.Target.END);
                case 16 -> updateSchedule(player, schedule.suitId, true, start, System.currentTimeMillis());
                case 19 -> updateSchedule(player, schedule.suitId, true, start, end > 0 ? end - day : System.currentTimeMillis() - day);
                case 20 -> updateSchedule(player, schedule.suitId, true, start, end > 0 ? end + day : System.currentTimeMillis() + day);
                case 21 -> updateSchedule(player, schedule.suitId, true, System.currentTimeMillis(), System.currentTimeMillis() + day);
                case 22 -> updateSchedule(player, schedule.suitId, true, System.currentTimeMillis(), System.currentTimeMillis() + day * 7);
                case 23 -> updateSchedule(player, schedule.suitId, true, System.currentTimeMillis(), System.currentTimeMillis() + day * 30);
                case 24 -> updateSchedule(player, schedule.suitId, true, 0L, end);
                case 25 -> updateSchedule(player, schedule.suitId, true, start, 0L);
                case 26 -> openCrateAdminInventory(player, crate);
                default -> { }
            }
        } else if (holder instanceof HistoryHolder history) {
            int slot = event.getRawSlot();
            if (slot == 45) { openAdminDashboard(player); return; }
            if (slot == 48 && history.page > 0) { openHistory(player, history.page - 1); return; }
            if (slot == 50) { openHistory(player, history.page + 1); return; }
            if (slot == 49) { player.closeInventory(); return; }
            String key = history.entries.get(slot);
            if (key != null) openHistoryDetail(player, key);
        } else if (holder instanceof HistoryDetailHolder detail) {
            if (event.getRawSlot() == 22) restoreArchived(player, detail.archiveKey);
            else if (event.getRawSlot() == 26) openHistory(player, 0);
        } else if (holder instanceof AnnouncementHolder) {
            if (event.getRawSlot() == 26) { openAdminDashboard(player); return; }
            switch (event.getRawSlot()) {
                case 10 -> saveGlobalSetting(player, "announcements.full-set.broadcast",
                    !plugin.getConfig().getBoolean("announcements.full-set.broadcast", true));
                case 12 -> saveGlobalSetting(player, "announcements.full-set.webhook.enabled",
                    !plugin.getConfig().getBoolean("announcements.full-set.webhook.enabled", false));
                case 14 -> requestTextInput(player, TextInputKind.WEBHOOK_URL);
                case 16 -> requestTextInput(player, TextInputKind.BROADCAST_MESSAGE);
                case 20 -> requestTextInput(player, TextInputKind.WEBHOOK_MESSAGE);
                default -> { }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAsyncChatInput(AsyncChatEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        ScheduleInput scheduleInput = pendingScheduleInputs.remove(playerId);
        PendingTextInput textInput = pendingTextInputs.remove(playerId);
        if (scheduleInput == null && textInput == null) return;
        event.setCancelled(true);
        String message = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline()) return;
            if (message.equalsIgnoreCase("cancel") || message.equalsIgnoreCase("取消")) {
                player.sendMessage(Component.text(plugin.text("已取消輸入。"), NamedTextColor.YELLOW));
                if (scheduleInput != null) {
                    CrateDefinition crate = crates.get(scheduleInput.suitId());
                    if (crate != null) openScheduleEditor(player, crate);
                } else if (textInput != null && textInput.kind() == TextInputKind.CRATE_NAME) {
                    CrateDefinition crate = crates.get(textInput.suitId());
                    if (crate != null) openCrateAdminInventory(player, crate);
                } else openAnnouncementSettings(player);
                return;
            }
            if (scheduleInput != null) {
                CrateDefinition crate = crates.get(scheduleInput.suitId());
                if (crate == null) return;
                long parsed;
                try { parsed = message.equalsIgnoreCase("clear") ? 0L : parseScheduleTime(message); }
                catch (DateTimeParseException ex) {
                    player.sendMessage(Component.text(plugin.text("日期格式錯誤，請使用 yyyy-MM-dd HH:mm，例如 2026-12-24 18:00。"), NamedTextColor.RED));
                    requestScheduleInput(player, scheduleInput.suitId(), scheduleInput.target());
                    return;
                }
                long start = scheduleInput.target() == ScheduleInput.Target.START ? parsed : crate.startAtMillis();
                long end = scheduleInput.target() == ScheduleInput.Target.END ? parsed : crate.endAtMillis();
                updateSchedule(player, scheduleInput.suitId(), true, start, end);
                return;
            }
            if (textInput != null) {
                if (message.isBlank() || message.length() > 240) {
                    player.sendMessage(Component.text(plugin.text("內容不可空白，且最多 240 個字元。"), NamedTextColor.RED));
                    if (textInput.kind() == TextInputKind.CRATE_NAME) {
                        CrateDefinition crate = crates.get(textInput.suitId());
                        if (crate != null) openCrateAdminInventory(player, crate);
                    } else openAnnouncementSettings(player);
                    return;
                }
                if (textInput.kind() == TextInputKind.CRATE_NAME) {
                    renameCrate(player, textInput.suitId(), message);
                    return;
                }
                String path = switch (textInput.kind()) {
                    case WEBHOOK_URL -> "announcements.full-set.webhook.url";
                    case BROADCAST_MESSAGE -> "announcements.full-set.broadcast-message";
                    case WEBHOOK_MESSAGE -> "announcements.full-set.webhook.message";
                    case CRATE_NAME -> throw new IllegalStateException("Crate name input must be handled before global settings.");
                };
                saveGlobalSetting(player, path, message);
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pendingScheduleInputs.remove(event.getPlayer().getUniqueId());
        pendingTextInputs.remove(event.getPlayer().getUniqueId());
        RollSession session = activeRolls.get(event.getPlayer().getUniqueId());
        if (session != null) finish(session, false);
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof ItemPrizeSelectorHolder) event.setCancelled(true);
    }

    public void shutdown() {
        if (archiveTask != null) archiveTask.cancel();
        for (RollSession session : new ArrayList<>(activeRolls.values())) finish(session, false);
        pendingScheduleInputs.clear();
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(Component.text(plugin.text(name), NamedTextColor.GOLD, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
        meta.lore(lore.stream().map(line -> Component.text(plugin.text(line), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)).toList());
        stack.setItemMeta(meta);
        return stack;
    }

    private static final class AdminDashboardHolder implements InventoryHolder {
        private Inventory inventory;
        private final int page;
        private final Map<Integer, String> suits = new HashMap<>();
        private AdminDashboardHolder(int page) { this.page = page; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class ShopHolder implements InventoryHolder {
        private Inventory inventory;
        private final int page;
        private final Map<Integer, String> suits = new HashMap<>();
        private ShopHolder(int page) { this.page = page; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class CrateHolder implements InventoryHolder {
        private Inventory inventory;
        private final String suitId;
        private CrateHolder(String suitId) { this.suitId = suitId; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class AdminCrateHolder implements InventoryHolder {
        private Inventory inventory;
        private final String suitId;
        private final Map<Integer, String> prizes = new HashMap<>();
        private AdminCrateHolder(String suitId) { this.suitId = suitId; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class ItemPrizeSelectorHolder implements InventoryHolder {
        private Inventory inventory;
        private final String suitId;
        private ItemPrizeSelectorHolder(String suitId) { this.suitId = suitId; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class PrizeEditorHolder implements InventoryHolder {
        private Inventory inventory; private final String suitId, prizeId;
        private PrizeEditorHolder(String suitId, String prizeId) { this.suitId = suitId; this.prizeId = prizeId; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class AnimationEditorHolder implements InventoryHolder {
        private Inventory inventory; private final String suitId;
        private AnimationEditorHolder(String suitId) { this.suitId = suitId; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class ScheduleEditorHolder implements InventoryHolder {
        private Inventory inventory;
        private final String suitId;
        private ScheduleEditorHolder(String suitId) { this.suitId = suitId; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class HistoryHolder implements InventoryHolder {
        private Inventory inventory;
        private final int page;
        private final Map<Integer, String> entries = new HashMap<>();
        private HistoryHolder(int page) { this.page = page; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class HistoryDetailHolder implements InventoryHolder {
        private Inventory inventory;
        private final String archiveKey;
        private HistoryDetailHolder(String archiveKey) { this.archiveKey = archiveKey; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class AnnouncementHolder implements InventoryHolder {
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class PlayerAdminListHolder implements InventoryHolder {
        private Inventory inventory;
        private final int page;
        private final Map<Integer, UUID> players = new HashMap<>();
        private PlayerAdminListHolder(int page) { this.page = page; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class PlayerManageHolder implements InventoryHolder {
        private Inventory inventory;
        private final UUID targetId;
        private final String targetName;
        private final int returnListPage;
        private PlayerManageHolder(UUID targetId, String targetName, int returnListPage) {
            this.targetId = targetId; this.targetName = targetName; this.returnListPage = returnListPage;
        }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class PlayerWearPartsHolder implements InventoryHolder {
        private Inventory inventory;
        private final UUID targetId;
        private final String targetName;
        private final int returnListPage;
        private final Map<Integer, WearablePart> parts = new HashMap<>();
        private PlayerWearPartsHolder(UUID targetId, String targetName, int returnListPage) {
            this.targetId = targetId; this.targetName = targetName; this.returnListPage = returnListPage;
        }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class PlayerWearAccessoriesHolder implements InventoryHolder {
        private Inventory inventory;
        private final UUID targetId;
        private final String targetName;
        private final WearablePart part;
        private final int page;
        private final int returnListPage;
        private final Map<Integer, String> accessories = new HashMap<>();
        private PlayerWearAccessoriesHolder(UUID targetId, String targetName, WearablePart part, int page, int returnListPage) {
            this.targetId = targetId; this.targetName = targetName; this.part = part;
            this.page = page; this.returnListPage = returnListPage;
        }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class PlayerOwnedAccessoriesHolder implements InventoryHolder {
        private Inventory inventory;
        private final UUID targetId;
        private final String targetName;
        private final int page;
        private final int returnListPage;
        private final Map<Integer, String> accessories = new HashMap<>();
        private PlayerOwnedAccessoriesHolder(UUID targetId, String targetName, int page, int returnListPage) {
            this.targetId = targetId; this.targetName = targetName; this.page = page; this.returnListPage = returnListPage;
        }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class PlayerAddAccessoriesHolder implements InventoryHolder {
        private Inventory inventory;
        private final UUID targetId;
        private final String targetName;
        private final int page;
        private final int returnPage;
        private final int returnListPage;
        private final Map<Integer, String> accessories = new HashMap<>();
        private PlayerAddAccessoriesHolder(UUID targetId, String targetName, int page, int returnPage, int returnListPage) {
            this.targetId = targetId; this.targetName = targetName; this.page = page;
            this.returnPage = returnPage; this.returnListPage = returnListPage;
        }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class PlayerRemoveConfirmHolder implements InventoryHolder {
        private Inventory inventory;
        private final UUID targetId;
        private final String targetName;
        private final String fullId;
        private final int returnPage;
        private final int returnListPage;
        private PlayerRemoveConfirmHolder(UUID targetId, String targetName, String fullId, int returnPage, int returnListPage) {
            this.targetId = targetId; this.targetName = targetName; this.fullId = fullId;
            this.returnPage = returnPage; this.returnListPage = returnListPage;
        }
        @Override public Inventory getInventory() { return inventory; }
    }

    private record ArchivedCrate(String key, File file, CrateDefinition crate) { }
    private record ScheduleInput(String suitId, Target target) {
        private enum Target { START, END }
    }
    private record PendingTextInput(TextInputKind kind, String suitId) { }
    private enum TextInputKind { WEBHOOK_URL, BROADCAST_MESSAGE, WEBHOOK_MESSAGE, CRATE_NAME }

    private static final class RollSession {
        private final UUID playerId;
        private final CrateDefinition crate;
        private final CratePrize outcome;
        private final Inventory inventory;
        private int elapsed;
        private boolean finished;
        private BukkitTask task;
        private RollSession(UUID playerId, CrateDefinition crate, CratePrize outcome, Inventory inventory) {
            this.playerId = playerId;
            this.crate = crate;
            this.outcome = outcome;
            this.inventory = inventory;
        }
    }
}
