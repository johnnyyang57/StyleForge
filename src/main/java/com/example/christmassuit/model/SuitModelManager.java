package com.example.christmassuit.model;

import com.example.christmassuit.equipment.WearablePart;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.logging.Level;

/** Loads independent model/<suit>/model.yml and particles.yml packages. */
public final class SuitModelManager {
    private static final Pattern SAFE_ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    private final JavaPlugin plugin;
    private final Map<String, SuitDefinition> suits = new LinkedHashMap<>();
    private final Map<String, AccessoryDefinition> accessories = new LinkedHashMap<>();

    public SuitModelManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void loadDefaultsAndReload() {
        copyDefault("model/christmas/model.yml");
        copyDefault("model/christmas/particles.yml");
        copyDefault("shop/christmas.yml");
        copyDefault("templates/model.yml");
        copyDefault("templates/particles.yml");
        copyDefault("templates/shop.yml");
        reload();
    }

    private void copyDefault(String resource) {
        File target = new File(plugin.getDataFolder(), resource.replace('/', File.separatorChar));
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IllegalStateException("Could not create folder " + parent);
        }
        if (!target.exists()) plugin.saveResource(resource, false);
    }

    public void reload() {
        suits.clear();
        accessories.clear();
        File modelRoot = new File(plugin.getDataFolder(), "model");
        if (!modelRoot.exists() && !modelRoot.mkdirs()) {
            throw new IllegalStateException("Could not create model folder");
        }
        File[] folders = modelRoot.listFiles(File::isDirectory);
        if (folders == null) return;
        java.util.Arrays.sort(folders, Comparator.comparing(File::getName));
        for (File folder : folders) loadSuit(folder);
        plugin.getLogger().info("Loaded " + suits.size() + " suit model package(s), " + accessories.size() + " accessory definition(s).");
    }

    private void loadSuit(File folder) {
        String folderId = folder.getName().toLowerCase(Locale.ROOT);
        if (!SAFE_ID.matcher(folderId).matches()) {
            plugin.getLogger().warning("Skipping invalid suit folder id: " + folder.getName());
            return;
        }
        File modelFile = new File(folder, "model.yml");
        File particleFile = new File(folder, "particles.yml");
        if (!modelFile.isFile()) {
            plugin.getLogger().warning("Skipping suit '" + folderId + "': model.yml is missing.");
            return;
        }
        FileConfiguration model = YamlConfiguration.loadConfiguration(modelFile);
        FileConfiguration particles = particleFile.isFile()
            ? YamlConfiguration.loadConfiguration(particleFile) : new YamlConfiguration();
        String configuredId = model.getString("suit.id", folderId);
        if (!folderId.equalsIgnoreCase(configuredId)) {
            plugin.getLogger().warning("Suit id mismatch in " + modelFile + "; folder name is authoritative: " + folderId);
        }
        List<AccessoryDefinition> definitions = new ArrayList<>();
        ConfigurationSection section = model.getConfigurationSection("accessories");
        if (section != null) {
            for (String accessoryId : section.getKeys(false)) {
                if (!SAFE_ID.matcher(accessoryId).matches()) {
                    plugin.getLogger().warning("Skipping invalid accessory id " + folderId + ":" + accessoryId);
                    continue;
                }
                ConfigurationSection accessory = section.getConfigurationSection(accessoryId);
                if (accessory == null) continue;
                WearablePart part = WearablePart.fromId(accessory.getString("part", ""));
                if (part == null) {
                    plugin.getLogger().warning("Accessory " + folderId + ":" + accessoryId + " has invalid part.");
                    continue;
                }
                String modelKey = accessory.getString("model-key", part.id());
                ConfigurationSection modelSection = model.getConfigurationSection("models." + modelKey);
                if (modelSection == null || modelSection.getMapList("nodes").isEmpty()) {
                    plugin.getLogger().warning("Accessory " + folderId + ":" + accessoryId + " has no model nodes at models." + modelKey + ".nodes");
                    continue;
                }
                Material icon = Material.matchMaterial(accessory.getString("icon", part.icon().name()));
                if (icon == null || !icon.isItem()) icon = part.icon();
                AccessoryDefinition definition = new AccessoryDefinition(
                    folderId,
                    accessoryId,
                    accessory.getString("display-name", accessoryId),
                    accessory.getString("description", ""),
                    part,
                    icon,
                    modelKey,
                    modelSection
                );
                definitions.add(definition);
                accessories.put(definition.fullId(), definition);
            }
        }
        String displayName = model.getString("suit.display-name", folderId);
        String description = model.getString("suit.description", "");
        String crateId = model.getString("suit.crate-id", folderId);
        suits.put(folderId, new SuitDefinition(folderId, displayName, description, crateId,
            folder, model, particles, List.copyOf(definitions)));
    }

    public Collection<SuitDefinition> getSuits() { return List.copyOf(suits.values()); }
    public SuitDefinition getSuit(String id) { return id == null ? null : suits.get(id.toLowerCase(Locale.ROOT)); }
    public AccessoryDefinition getAccessory(String fullId) {
        return fullId == null ? null : accessories.get(normalizeFullId(fullId));
    }
    public Collection<AccessoryDefinition> getAccessories() { return List.copyOf(accessories.values()); }

    public List<AccessoryDefinition> getAccessories(WearablePart part) {
        return accessories.values().stream().filter(def -> def.part() == part).toList();
    }

    public List<AccessoryDefinition> getAccessories(String suitId, WearablePart part) {
        SuitDefinition suit = getSuit(suitId);
        if (suit == null) return List.of();
        return part == null ? suit.accessories()
            : suit.accessories().stream().filter(def -> def.part() == part).toList();
    }

    public FileConfiguration getModelConfig(AccessoryDefinition definition) {
        SuitDefinition suit = getSuit(definition.suitId());
        return suit == null ? null : suit.model();
    }

    public FileConfiguration getParticleConfig(String suitId) {
        SuitDefinition suit = getSuit(suitId);
        return suit == null ? new YamlConfiguration() : suit.particles();
    }

    public boolean saveModel(String suitId) {
        SuitDefinition suit = getSuit(suitId);
        if (suit == null) return false;
        try {
            suit.model().save(new File(suit.folder(), "model.yml"));
            reload();
            return true;
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "Could not save model package " + suitId, ex);
            return false;
        }
    }

    public boolean reloadParticleFile(String suitId) {
        SuitDefinition suit = getSuit(suitId);
        if (suit == null) return false;
        File file = new File(suit.folder(), "particles.yml");
        SuitDefinition updated = new SuitDefinition(suit.id(), suit.displayName(), suit.description(),
            suit.crateId(), suit.folder(), suit.model(),
            file.isFile() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration(), suit.accessories());
        suits.put(suitId.toLowerCase(Locale.ROOT), updated);
        return true;
    }

    public static String normalizeFullId(String fullId) {
        return fullId.trim().toLowerCase(Locale.ROOT);
    }
}
