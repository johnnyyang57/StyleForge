package com.example.christmassuit.equipment;

import java.util.UUID;

public final class EquipmentManager {
    private final EquipmentStorage storage;

    public EquipmentManager(EquipmentStorage storage) {
        this.storage = storage;
    }

    public PlayerEquipment get(UUID uuid) {
        return storage.get(uuid);
    }

    public boolean toggle(UUID uuid, WearablePart part) {
        boolean enabled = storage.get(uuid).toggle(part);
        storage.save();
        return enabled;
    }

    public void clear(UUID uuid) {
        storage.get(uuid).clear();
        storage.save();
    }

    public void set(UUID uuid, WearablePart part, boolean enabled) {
        storage.get(uuid).set(part, enabled);
        storage.save();
    }

    public void save() {
        storage.save();
    }
}
