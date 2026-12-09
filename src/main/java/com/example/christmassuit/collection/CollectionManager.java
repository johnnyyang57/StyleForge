package com.example.christmassuit.collection;

import com.example.christmassuit.equipment.EquipmentManager;
import com.example.christmassuit.equipment.WearablePart;
import com.example.christmassuit.model.AccessoryDefinition;
import com.example.christmassuit.model.SuitModelManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** Per-player permanent accessory ownership and equipped selections. */
public final class CollectionManager {
    private final JavaPlugin plugin;
    private final SuitModelManager models;
    private final EquipmentManager legacyEquipment;
    private final File folder;
    private final Map<UUID, Profile> profiles = new HashMap<>();

    public CollectionManager(JavaPlugin plugin, SuitModelManager models, EquipmentManager legacyEquipment) {
        this.plugin = plugin;
        this.models = models;
        this.legacyEquipment = legacyEquipment;
        this.folder = new File(plugin.getDataFolder(), plugin.getConfig().getString("storage.player-data-folder", "playerdata"));
        if (!folder.exists() && !folder.mkdirs()) throw new IllegalStateException("Could not create playerdata folder");
    }

    public Profile get(UUID uuid) {
        return profiles.computeIfAbsent(uuid, this::load);
    }

    /** Records a stable player name so offline profiles remain recognizable in the admin GUI. */
    public void rememberPlayer(Player player) {
        if (player == null) return;
        Profile profile = get(player.getUniqueId());
        String name = player.getName();
        if (!name.equals(profile.lastKnownName)) {
            profile.lastKnownName = name;
            save(player.getUniqueId(), profile);
        }
    }

    public String lastKnownName(UUID uuid) {
        String cached = get(uuid).lastKnownName;
        if (cached != null && !cached.isBlank()) return cached;
        String bukkitName = Bukkit.getOfflinePlayer(uuid).getName();
        return bukkitName == null || bukkitName.isBlank() ? uuid.toString() : bukkitName;
    }

    /** Returns UUIDs from both cached profiles and persisted playerdata files. */
    public Set<UUID> knownPlayerUuids() {
        Set<UUID> result = new LinkedHashSet<>(profiles.keySet());
        File[] files = folder.listFiles((dir, name) -> name.toLowerCase(java.util.Locale.ROOT).endsWith(".yml"));
        if (files != null) {
            for (File file : files) {
                String raw = file.getName().substring(0, file.getName().length() - 4);
                try { result.add(UUID.fromString(raw)); }
                catch (IllegalArgumentException ignored) { /* Ignore non-player YAML files. */ }
            }
        }
        for (Player player : Bukkit.getOnlinePlayers()) result.add(player.getUniqueId());
        return Set.copyOf(result);
    }

    private Profile load(UUID uuid) {
        File file = new File(folder, uuid + ".yml");
        Profile profile = new Profile();
        if (file.isFile()) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            profile.lastKnownName = yaml.getString("last-known-name", "");
            for (String ownedId : yaml.getStringList("owned-accessories")) {
                profile.owned.add(SuitModelManager.normalizeFullId(ownedId));
            }
            for (WearablePart part : WearablePart.values()) {
                String equipped = yaml.getString("equipped." + part.id());
                if (equipped == null) continue;
                equipped = SuitModelManager.normalizeFullId(equipped);
                if (models.getAccessory(equipped) != null && profile.owned.contains(equipped)) {
                    profile.equipped.put(part, equipped);
                }
            }
        } else {
            for (String id : plugin.getConfig().getStringList("collection.starter-accessories")) {
                if (models.getAccessory(id) != null) profile.owned.add(SuitModelManager.normalizeFullId(id));
            }
            if (plugin.getConfig().getBoolean("collection.migrate-legacy-equipment", true)) {
                for (WearablePart part : WearablePart.values()) {
                    if (!legacyEquipment.get(uuid).isEquipped(part)) continue;
                    List<AccessoryDefinition> candidates = models.getAccessories(part);
                    if (!candidates.isEmpty()) {
                        String id = candidates.get(0).fullId();
                        profile.owned.add(id);
                        profile.equipped.put(part, id);
                    }
                }
            }
            save(uuid, profile);
        }
        syncLegacy(uuid, profile);
        return profile;
    }

    public boolean owns(UUID uuid, String fullId) { return get(uuid).owned.contains(SuitModelManager.normalizeFullId(fullId)); }
    public Set<String> owned(UUID uuid) { return Set.copyOf(get(uuid).owned); }
    public List<AccessoryDefinition> owned(UUID uuid, WearablePart part) {
        Profile profile = get(uuid);
        List<AccessoryDefinition> result = new ArrayList<>();
        for (String id : profile.owned) {
            AccessoryDefinition definition = models.getAccessory(id);
            if (definition != null && definition.part() == part) result.add(definition);
        }
        result.sort(java.util.Comparator.comparing(AccessoryDefinition::suitId).thenComparing(AccessoryDefinition::id));
        return result;
    }

    public String equipped(UUID uuid, WearablePart part) { return get(uuid).equipped.get(part); }

    public boolean grant(UUID uuid, String fullId) {
        AccessoryDefinition definition = models.getAccessory(fullId);
        if (definition == null) return false;
        boolean added = get(uuid).owned.add(definition.fullId());
        if (added) save(uuid);
        return added;
    }

    /** Permanently removes an accessory from a player's persistent profile, including offline profiles.
     * Unknown/retired IDs are removable as well, so stale collections can be cleaned from the admin GUI.
     */
    public boolean revoke(UUID uuid, String fullId) {
        if (fullId == null || fullId.isBlank()) return false;
        String normalized = SuitModelManager.normalizeFullId(fullId);
        AccessoryDefinition definition = models.getAccessory(normalized);
        String canonicalId = definition == null ? normalized : definition.fullId();
        Profile profile = get(uuid);
        boolean removed = profile.owned.remove(canonicalId);
        if (!removed) return false;
        profile.equipped.entrySet().removeIf(entry -> entry.getValue().equals(canonicalId));
        syncLegacy(uuid, profile);
        save(uuid, profile);
        return true;
    }

    public boolean equip(UUID uuid, String fullId) {
        AccessoryDefinition definition = models.getAccessory(fullId);
        if (definition == null) return false;
        Profile profile = get(uuid);
        if (!profile.owned.contains(definition.fullId())) return false;
        profile.equipped.put(definition.part(), definition.fullId());
        syncLegacy(uuid, profile);
        save(uuid);
        return true;
    }

    public void unequip(UUID uuid, WearablePart part) {
        Profile profile = get(uuid);
        profile.equipped.remove(part);
        syncLegacy(uuid, profile);
        save(uuid);
    }

    public void clearEquipped(UUID uuid) {
        Profile profile = get(uuid);
        profile.equipped.clear();
        syncLegacy(uuid, profile);
        save(uuid);
    }

    public void save(UUID uuid) { save(uuid, get(uuid)); }

    private void save(UUID uuid, Profile profile) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("schema-version", 1);
        if (profile.lastKnownName != null && !profile.lastKnownName.isBlank()) {
            yaml.set("last-known-name", profile.lastKnownName);
        }
        yaml.set("owned-accessories", profile.owned.stream().sorted().toList());
        for (WearablePart part : WearablePart.values()) yaml.set("equipped." + part.id(), profile.equipped.get(part));
        try {
            yaml.save(new File(folder, uuid + ".yml"));
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "Could not save collection for " + uuid, ex);
        }
    }

    public void saveAll() {
        for (Map.Entry<UUID, Profile> entry : profiles.entrySet()) save(entry.getKey(), entry.getValue());
    }

    private void syncLegacy(UUID uuid, Profile profile) {
        for (WearablePart part : WearablePart.values()) legacyEquipment.set(uuid, part, profile.equipped.containsKey(part));
    }

    public static final class Profile {
        private final Set<String> owned = new HashSet<>();
        private final EnumMap<WearablePart, String> equipped = new EnumMap<>(WearablePart.class);
        private String lastKnownName = "";
    }
}
