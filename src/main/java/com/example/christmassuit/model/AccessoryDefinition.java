package com.example.christmassuit.model;

import com.example.christmassuit.equipment.WearablePart;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

/** One independently collectible accessory within a suit model package. */
public record AccessoryDefinition(
    String suitId,
    String id,
    String displayName,
    String description,
    WearablePart part,
    Material icon,
    String modelKey,
    ConfigurationSection modelSection
) {
    public String fullId() {
        return suitId + ":" + id;
    }
}
