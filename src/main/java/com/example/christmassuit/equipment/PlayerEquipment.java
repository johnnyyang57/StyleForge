package com.example.christmassuit.equipment;

import java.util.EnumMap;
import java.util.Map;

public final class PlayerEquipment {
    private final EnumMap<WearablePart, Boolean> enabled = new EnumMap<>(WearablePart.class);

    public PlayerEquipment() {
        for (WearablePart part : WearablePart.values()) enabled.put(part, false);
    }

    public boolean isEquipped(WearablePart part) {
        return Boolean.TRUE.equals(enabled.get(part));
    }

    public boolean toggle(WearablePart part) {
        boolean next = !isEquipped(part);
        enabled.put(part, next);
        return next;
    }

    public void set(WearablePart part, boolean value) {
        enabled.put(part, value);
    }

    public void clear() {
        for (WearablePart part : WearablePart.values()) enabled.put(part, false);
    }

    public boolean hasAny() {
        return enabled.values().stream().anyMatch(Boolean.TRUE::equals);
    }

    public Map<WearablePart, Boolean> snapshot() {
        return new EnumMap<>(enabled);
    }
}
