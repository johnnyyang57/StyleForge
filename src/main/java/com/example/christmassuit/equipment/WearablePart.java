package com.example.christmassuit.equipment;

import org.bukkit.Material;

/** The three final Christmas accessories. No clothing, pants, or shoes are included. */
public enum WearablePart {
    HAT("hat", "聖誕帽", Material.RED_WOOL),
    SHOULDER("shoulder", "雪人肩飾", Material.SNOW_BLOCK),
    BACK("back", "拐杖糖背飾", Material.SUGAR_CANE);

    private final String id;
    private final String displayName;
    private final Material icon;

    WearablePart(String id, String displayName, Material icon) {
        this.id = id;
        this.displayName = displayName;
        this.icon = icon;
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public Material icon() { return icon; }

    public static WearablePart fromId(String id) {
        if (id == null) return null;
        for (WearablePart part : values()) {
            if (part.id.equalsIgnoreCase(id)) return part;
        }
        return null;
    }
}
