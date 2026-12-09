package com.example.christmassuit;

import com.example.christmassuit.collection.CollectionManager;
import com.example.christmassuit.command.ChristmasCommand;
import com.example.christmassuit.command.WearableMenu;
import com.example.christmassuit.economy.VaultEconomyHook;
import com.example.christmassuit.effect.ChristmasSetEffectManager;
import com.example.christmassuit.equipment.EquipmentManager;
import com.example.christmassuit.equipment.EquipmentStorage;
import com.example.christmassuit.model.SuitModelManager;
import com.example.christmassuit.renderer.NativeDisplayRenderer;
import com.example.christmassuit.renderer.VirtualPassengerPacketBridge;
import com.example.christmassuit.shop.ShopManager;
import com.example.christmassuit.integration.AnnouncementManager;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.Path;

public final class ChristmasSuitPlugin extends JavaPlugin {
    private EquipmentManager equipmentManager;
    private SuitModelManager modelManager;
    private CollectionManager collectionManager;
    private NativeDisplayRenderer renderer;
    private ChristmasSetEffectManager effectManager;
    private VirtualPassengerPacketBridge packetBridge;
    private VaultEconomyHook economyHook;
    private ShopManager shopManager;
    private AnnouncementManager announcementManager;
    private MessageCatalog messageCatalog;

    @Override
    public void onEnable() {
        try {
            migrateLegacyDataFolder();
        } catch (IOException ex) {
            getLogger().severe("Could not migrate legacy plugins/ChristmasSuit data into plugins/StyleForge: " + ex.getMessage());
            ex.printStackTrace();
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        saveDefaultConfig();
        messageCatalog = new MessageCatalog(this);
        messageCatalog.reload();
        try {
            modelManager = new SuitModelManager(this);
            modelManager.loadDefaultsAndReload();
            migrateLegacyConfiguration();
            migrateWebhookSettings();
            modelManager.reload();
        } catch (Exception ex) {
            getLogger().severe("Could not initialise config/model packages: " + ex.getMessage());
            ex.printStackTrace();
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        String storageFile = getConfig().getString("storage.file", "equipment.yml");
        String playerDataFolder = getConfig().getString("storage.player-data-folder", "playerdata");
        if (playerDataFolder == null || playerDataFolder.isBlank() || playerDataFolder.contains("..")
            || playerDataFolder.contains("/") || playerDataFolder.contains("\\")) {
            getLogger().severe("storage.player-data-folder must be a simple directory name inside the plugin data folder.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (storageFile == null || storageFile.isBlank() || storageFile.contains("..") || storageFile.contains("/")) {
            getLogger().severe("storage.file must be a simple file name inside the plugin data folder.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        Plugin packetEvents = getServer().getPluginManager().getPlugin("packetevents");
        if (packetEvents == null || !packetEvents.isEnabled() || !isVersionAtLeast(packetEvents.getDescription().getVersion(), 2, 14, 0)) {
            String found = packetEvents == null ? "not installed" : packetEvents.getDescription().getVersion();
            getLogger().severe("PacketEvents 2.14.0+ is required for the virtual passenger renderer (found: " + found + ").");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        try {
            if (modelManager.getSuits().isEmpty()) throw new IllegalStateException("No suit model packages found in model/<suit-id>/model.yml");

            equipmentManager = new EquipmentManager(new EquipmentStorage(this, storageFile));
            collectionManager = new CollectionManager(this, modelManager, equipmentManager);
            economyHook = new VaultEconomyHook(this);
            economyHook.hook();

            packetBridge = new VirtualPassengerPacketBridge(this);
            packetBridge.register();
            renderer = new NativeDisplayRenderer(this, packetBridge);
            effectManager = new ChristmasSetEffectManager(this);
            WearableMenu wearableMenu = new WearableMenu(this, renderer);
            shopManager = new ShopManager(this, modelManager, collectionManager, economyHook);
            announcementManager = new AnnouncementManager(this);
            shopManager.reload();

            getServer().getPluginManager().registerEvents(wearableMenu, this);
            getServer().getPluginManager().registerEvents(shopManager, this);
            getServer().getPluginManager().registerEvents(new PlayerLifecycleListener(this, renderer, effectManager), this);
            if (getConfig().getBoolean("integrations.skins-restorer.enabled", true)) {
                Plugin skinsRestorer = getServer().getPluginManager().getPlugin("SkinsRestorer");
                if (skinsRestorer != null && skinsRestorer.isEnabled()) {
                    try {
                        // Load the API-dependent bridge only after the optional plugin is present.
                        Class<?> bridgeClass = Class.forName(
                            "com.example.christmassuit.integration.SkinsRestorerBridge", true, getClass().getClassLoader());
                        Object bridge = bridgeClass.getConstructor(ChristmasSuitPlugin.class,
                            NativeDisplayRenderer.class, ChristmasSetEffectManager.class)
                            .newInstance(this, renderer, effectManager);
                        bridgeClass.getMethod("registerIfAvailable").invoke(bridge);
                    } catch (ReflectiveOperationException | LinkageError ex) {
                        getLogger().warning("SkinsRestorer is enabled but its integration could not be loaded: " + ex.getMessage());
                    }
                } else {
                    getLogger().info("SkinsRestorer integration is disabled because the optional plugin is not installed.");
                }
            }

            PluginCommand command = getCommand("styleforge");
            if (command == null) throw new IllegalStateException("Command 'styleforge' is missing from plugin.yml");
            ChristmasCommand executor = new ChristmasCommand(this, wearableMenu, shopManager);
            command.setExecutor(executor);
            command.setTabCompleter(executor);

            renderer.start();
            renderer.refreshAllOnline();
            effectManager.restoreAllOnline();
            getLogger().info("StyleForge 1.0.0（造型工坊） enabled: modular suits, scheduled crates, archives, GUI management and optional integrations.");
            getLogger().info("Loaded suits=" + modelManager.getSuits().size() + ", accessories=" + modelManager.getAccessories().size()
                + ", crates=" + shopManager.getCrateCount() + ", vault=" + economyHook.isAvailable());
        } catch (Exception ex) {
            getLogger().severe("StyleForge failed to enable: " + ex.getMessage());
            ex.printStackTrace();
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    /**
     * Copies legacy ChristmasSuit data into the renamed StyleForge data folder.
     * Existing StyleForge files always win; legacy files are copied only when missing.
     * The old folder is intentionally retained as a backup and is never deleted.
     */
    private void migrateLegacyDataFolder() throws IOException {
        File targetFolder = getDataFolder();
        File pluginsFolder = targetFolder.getParentFile();
        if (pluginsFolder == null) return;
        File legacyFolder = new File(pluginsFolder, "ChristmasSuit");
        if (!legacyFolder.isDirectory() || legacyFolder.getCanonicalFile().equals(targetFolder.getCanonicalFile())) return;

        Files.createDirectories(targetFolder.toPath());
        int copiedFiles = 0;
        try (var paths = Files.walk(legacyFolder.toPath())) {
            for (Path source : paths.sorted().toList()) {
                Path relative = legacyFolder.toPath().relativize(source);
                if (relative.toString().isEmpty()) continue;
                Path destination = targetFolder.toPath().resolve(relative);
                if (Files.isDirectory(source)) {
                    Files.createDirectories(destination);
                } else if (!Files.exists(destination)) {
                    Path parent = destination.getParent();
                    if (parent != null) Files.createDirectories(parent);
                    Files.copy(source, destination);
                    copiedFiles++;
                }
            }
        }
        getLogger().info("Migrated " + copiedFiles + " legacy data file(s) from plugins/ChristmasSuit to plugins/StyleForge. "
            + "The original ChristmasSuit folder was kept as a backup; existing StyleForge files were not overwritten.");
    }

    /**
     * One-time migration from the 1.0.x monolithic config.yml layout.
     * Existing per-part model transforms are moved into model/christmas/model.yml;
     * renderer/storage settings are carried into the new small global config.yml.
     */
    private void migrateLegacyConfiguration() throws IOException {
        if (getConfig().getInt("schema-version", 0) >= 1) return;
        File configFile = new File(getDataFolder(), "config.yml");
        File backup = new File(getDataFolder(), "config.yml.pre-0.0.1-beta-" + System.currentTimeMillis() + ".bak");
        if (configFile.isFile()) Files.copy(configFile.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);

        ConfigurationSection legacyModels = getConfig().getConfigurationSection("models");
        File modelFile = new File(getDataFolder(), "model/christmas/model.yml");
        if (legacyModels != null && modelFile.isFile()) {
            YamlConfiguration modelYaml = YamlConfiguration.loadConfiguration(modelFile);
            for (var entry : legacyModels.getValues(true).entrySet()) {
                modelYaml.set("models." + entry.getKey(), entry.getValue());
            }
            modelYaml.set("migration.imported-from-legacy-config", true);
            modelYaml.save(modelFile);
            getLogger().info("Imported legacy models.* settings into model/christmas/model.yml.");
        }

        FileConfiguration oldConfig = getConfig();
        if (getResource("config.yml") == null) throw new IOException("Bundled config.yml resource is missing.");
        YamlConfiguration migrated;
        try (InputStreamReader reader = new InputStreamReader(getResource("config.yml"), StandardCharsets.UTF_8)) {
            migrated = YamlConfiguration.loadConfiguration(reader);
        }
        for (String path : new String[] {
            "renderer.view-range", "renderer.rotation-interpolation-duration", "renderer.shadow",
            "storage.file", "storage.player-data-folder", "debug.virtual-passengers"
        }) {
            if (oldConfig.contains(path)) migrated.set(path, oldConfig.get(path));
        }
        migrated.set("schema-version", 1);
        migrated.save(configFile);
        reloadConfig();
        getLogger().info("Migrated global config.yml to schema 1. Backup: " + backup.getName());
    }

    public void reloadAll() {
        reloadConfig();
        messageCatalog.reload();
        modelManager.reload();
        shopManager.reload();
        renderer.restartSyncTask();
        renderer.refreshAllOnline();
        effectManager.restoreAllOnline();
    }

    /** Adds announcement color and webhook defaults to existing installations. */
    private void migrateWebhookSettings() {
        boolean changed = false;
        if (!getConfig().contains("announcements.full-set.broadcast-color")) {
            getConfig().set("announcements.full-set.broadcast-color", "#55FFFF");
            changed = true;
        }
        if (!getConfig().contains("announcements.full-set.broadcast-bold")) {
            getConfig().set("announcements.full-set.broadcast-bold", true);
            changed = true;
        }
        if (!getConfig().contains("announcements.full-set.broadcast-prefix")) {
            getConfig().set("announcements.full-set.broadcast-prefix", "✦ 完整套裝達成 ✦ ");
            changed = true;
        }
        if (!getConfig().contains("announcements.full-set.webhook.enabled")) {
            getConfig().set("announcements.full-set.webhook.enabled", false);
            changed = true;
        }
        if (!getConfig().contains("announcements.full-set.webhook.url")) {
            getConfig().set("announcements.full-set.webhook.url", "");
            changed = true;
        }
        if (!getConfig().contains("announcements.full-set.webhook.message")) {
            String oldMessage = getConfig().getString("announcements.full-set.discord.message",
                "🎉 **{player}** 已集齊完整套裝 **{suit}**！");
            getConfig().set("announcements.full-set.webhook.message", oldMessage);
            changed = true;
        }
        if (changed) saveConfig();
    }

    @Override
    public void onDisable() {
        if (shopManager != null) shopManager.shutdown();
        if (collectionManager != null) collectionManager.saveAll();
        if (equipmentManager != null) equipmentManager.save();
        if (effectManager != null) effectManager.shutdown();
        if (renderer != null) renderer.shutdown();
        if (packetBridge != null) packetBridge.shutdown();
        Bukkit.getScheduler().cancelTasks(this);
    }

    private static boolean isVersionAtLeast(String version, int requiredMajor, int requiredMinor, int requiredPatch) {
        if (version == null) return false;
        String[] parts = version.split("[^0-9]+");
        int[] actual = new int[3];
        int index = 0;
        for (String part : parts) {
            if (part.isBlank()) continue;
            try { actual[index++] = Integer.parseInt(part); }
            catch (NumberFormatException ex) { return false; }
            if (index == 3) break;
        }
        if (index < 3) return false;
        if (actual[0] != requiredMajor) return actual[0] > requiredMajor;
        if (actual[1] != requiredMinor) return actual[1] > requiredMinor;
        return actual[2] >= requiredPatch;
    }

    public EquipmentManager getEquipmentManager() { return equipmentManager; }
    public SuitModelManager getModelManager() { return modelManager; }
    public CollectionManager getCollectionManager() { return collectionManager; }
    public NativeDisplayRenderer getRenderer() { return renderer; }
    public ChristmasSetEffectManager getEffectManager() { return effectManager; }
    public VaultEconomyHook getEconomyHook() { return economyHook; }
    public ShopManager getShopManager() { return shopManager; }
    public AnnouncementManager getAnnouncementManager() { return announcementManager; }

    /** New StyleForge permissions plus legacy ChristmasSuit nodes for painless upgrades. */
    public boolean hasAdminPermission(CommandSender sender) {
        return sender != null && (sender.hasPermission("styleforge.admin") || sender.hasPermission("christmassuit.admin"));
    }

    public boolean hasUsePermission(CommandSender sender) {
        return sender != null && (sender.hasPermission("styleforge.use") || sender.hasPermission("christmassuit.use")
            || hasAdminPermission(sender));
    }

    public String text(String source) { return messageCatalog == null ? source : messageCatalog.translate(source); }
}
