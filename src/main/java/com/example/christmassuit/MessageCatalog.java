package com.example.christmassuit;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Configurable player-facing text. Keys are the original default fragments so
 * administrators can override any fixed label without editing Java source. */
public final class MessageCatalog {
    private final ChristmasSuitPlugin plugin;
    private final Map<String, String> overrides = new LinkedHashMap<>();
    private List<String> replacementOrder = List.of();

    public MessageCatalog(ChristmasSuitPlugin plugin) {
        this.plugin = plugin;
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.isFile()) plugin.saveResource("messages.yml", false);
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = yaml.getConfigurationSection("texts");
        overrides.clear();
        if (section != null) collectTextOverrides(section, "");
        List<String> keys = new ArrayList<>(overrides.keySet());
        keys.sort(Comparator.comparingInt(String::length).reversed());
        replacementOrder = List.copyOf(keys);
    }

    /**
     * Bukkit treats dots inside YAML keys as configuration path separators. Text keys
     * such as "config.yml ..." therefore appear as nested sections; flatten those
     * sections back into their original dotted key instead of converting MemorySection
     * objects to visible chat text.
     */
    private void collectTextOverrides(ConfigurationSection section, String prefix) {
        for (String key : section.getKeys(false)) {
            Object value = section.get(key);
            String fullKey = prefix.isEmpty() ? key : prefix + "." + key;
            if (value instanceof ConfigurationSection child) {
                collectTextOverrides(child, fullKey);
            } else if (value != null) {
                overrides.put(fullKey, value.toString());
            }
        }
    }

    /** Translate registered fragments inside both static and dynamically composed UI text. */
    public String translate(String source) {
        if (source == null || source.isEmpty() || overrides.isEmpty()) return source;
        String result = source;
        for (String key : replacementOrder) {
            String replacement = overrides.get(key);
            if (!key.equals(replacement) && result.contains(key)) result = result.replace(key, replacement);
        }
        return result;
    }
}
