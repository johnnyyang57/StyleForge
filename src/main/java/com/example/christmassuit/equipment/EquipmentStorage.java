package com.example.christmassuit.equipment;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

public final class EquipmentStorage {
    private final JavaPlugin plugin;
    private final File file;
    private final Map<UUID, PlayerEquipment> cache = new HashMap<>();

    public EquipmentStorage(JavaPlugin plugin, String fileName) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), fileName);
        load();
    }

    private void load() {
        cache.clear();
        if (!file.isFile()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection players = yaml.getConfigurationSection("players");
        if (players == null) return;
        for (String key : players.getKeys(false)) {
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("Skipping invalid UUID in equipment storage: " + key);
                continue;
            }
            ConfigurationSection section = players.getConfigurationSection(key);
            if (section == null) continue;
            PlayerEquipment equipment = new PlayerEquipment();
            for (WearablePart part : WearablePart.values()) {
                equipment.set(part, section.getBoolean(part.id(), false));
            }
            cache.put(uuid, equipment);
        }
    }

    public PlayerEquipment get(UUID uuid) {
        return cache.computeIfAbsent(uuid, ignored -> new PlayerEquipment());
    }

    public void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, PlayerEquipment> entry : cache.entrySet()) {
            String base = "players." + entry.getKey();
            for (Map.Entry<WearablePart, Boolean> part : entry.getValue().snapshot().entrySet()) {
                yaml.set(base + "." + part.getKey().id(), part.getValue());
            }
        }
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("Could not create plugin data directory: " + parent);
            }
            yaml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "Could not save equipment file " + file, ex);
        }
    }
}
