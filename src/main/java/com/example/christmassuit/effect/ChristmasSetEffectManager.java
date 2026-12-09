package com.example.christmassuit.effect;

import com.example.christmassuit.ChristmasSuitPlugin;
import com.example.christmassuit.equipment.WearablePart;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Per-suit particle effects loaded from model/<suit>/particles.yml. */
public final class ChristmasSetEffectManager {
    private static final double RING_RADIUS = 0.62;
    private final ChristmasSuitPlugin plugin;
    private final Map<UUID, BukkitTask> activeTasks = new HashMap<>();
    private final Map<UUID, Integer> animationSteps = new HashMap<>();
    private final Map<UUID, String> activeSuit = new HashMap<>();

    public ChristmasSetEffectManager(ChristmasSuitPlugin plugin) { this.plugin = plugin; }

    public void onEquipmentChanged(Player player) {
        String suitId = getCompleteSuit(player.getUniqueId());
        if (suitId == null) {
            stop(player.getUniqueId());
            return;
        }
        if (!isRunningFor(player.getUniqueId(), suitId)) {
            playActivation(player, suitId);
            startContinuous(player, suitId);
        }
    }

    public void restore(Player player) {
        String suitId = getCompleteSuit(player.getUniqueId());
        if (suitId == null) {
            stop(player.getUniqueId());
            return;
        }
        if (!isRunningFor(player.getUniqueId(), suitId)) startContinuous(player, suitId);
    }

    public void restoreAllOnline() {
        for (Player player : Bukkit.getOnlinePlayers()) restore(player);
    }

    public void stopPlayer(Player player) { stop(player.getUniqueId()); }
    public boolean isRunning(UUID playerId) { return activeTasks.containsKey(playerId); }

    public void shutdown() {
        for (BukkitTask task : activeTasks.values()) if (task != null) task.cancel();
        activeTasks.clear();
        animationSteps.clear();
        activeSuit.clear();
    }

    private String getCompleteSuit(UUID uuid) {
        String suit = null;
        for (WearablePart part : WearablePart.values()) {
            String accessory = plugin.getCollectionManager().equipped(uuid, part);
            if (accessory == null) return null;
            int split = accessory.indexOf(':');
            if (split <= 0) return null;
            String current = accessory.substring(0, split);
            if (suit == null) suit = current;
            else if (!suit.equals(current)) return null;
        }
        return suit;
    }

    private boolean isRunningFor(UUID uuid, String suitId) {
        return activeTasks.containsKey(uuid) && suitId.equals(activeSuit.get(uuid));
    }

    private void startContinuous(Player player, String suitId) {
        UUID uuid = player.getUniqueId();
        stop(uuid);
        FileConfiguration particles = plugin.getModelManager().getParticleConfig(suitId);
        ConfigurationSection continuous = particles.getConfigurationSection("continuous");
        if (continuous == null || !continuous.getBoolean("enabled", true)) return;
        long interval = Math.max(1, continuous.getLong("interval-ticks", 8));
        animationSteps.put(uuid, 0);
        activeSuit.put(uuid, suitId);
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline() || !suitId.equals(getCompleteSuit(uuid))) {
                stop(uuid);
                return;
            }
            int step = animationSteps.merge(uuid, 1, Integer::sum);
            spawnContinuous(player, suitId, step);
        }, 1L, interval);
        activeTasks.put(uuid, task);
    }

    private void playActivation(Player player, String suitId) {
        FileConfiguration particles = plugin.getModelManager().getParticleConfig(suitId);
        ConfigurationSection activation = particles.getConfigurationSection("activation");
        if (activation == null || !activation.getBoolean("enabled", true)) return;
        Location origin = player.getLocation();
        World world = origin.getWorld();
        if (world == null) return;
        spawnBurst(world, origin, activation.getConfigurationSection("snowflake"));
        spawnBurst(world, origin, activation.getConfigurationSection("gold"));
        String soundName = activation.getString("sound", "BLOCK_NOTE_BLOCK_BELL");
        Sound sound = resolveSound(soundName);
        if (sound == null) {
            plugin.getLogger().warning("Invalid activation sound in " + suitId + "/particles.yml: " + soundName);
            return;
        }
        world.playSound(origin, sound, (float) activation.getDouble("sound-volume", 0.85),
            (float) activation.getDouble("sound-pitch", 1.25));
    }


    /**
     * Resolves modern namespaced sound keys and legacy Bukkit enum-style names
     * without using the deprecated Sound.valueOf API.
     * Accepted examples: minecraft:block.note_block.bell and BLOCK_NOTE_BLOCK_BELL.
     */
    private Sound resolveSound(String configuredName) {
        if (configuredName == null || configuredName.isBlank()) return null;
        String value = configuredName.trim();

        NamespacedKey key = NamespacedKey.fromString(value.toLowerCase(java.util.Locale.ROOT));
        if (key != null) {
            Sound direct = Registry.SOUND_EVENT.get(key);
            if (direct != null) return direct;
        }

        String legacyName = value.toUpperCase(java.util.Locale.ROOT);
        return Registry.SOUND_EVENT.stream()
            .filter(candidate -> {
                NamespacedKey candidateKey = Registry.SOUND_EVENT.getKey(candidate);
                return candidateKey != null
                    && candidateKey.getKey().toUpperCase(java.util.Locale.ROOT)
                        .replace('.', '_').equals(legacyName);
            })
            .findFirst()
            .orElse(null);
    }

    private void spawnBurst(World world, Location origin, ConfigurationSection section) {
        if (section == null) return;
        Particle particle = resolveParticle(section.getString("particle", "SNOWFLAKE"));
        if (particle == null) return;
        int count = Math.max(0, Math.min(256, section.getInt("count", 16)));
        double radius = section.getDouble("radius", 0.5);
        double heightBase = section.getDouble("height-base", 0.2);
        double heightStep = section.getDouble("height-step", 0.2);
        for (int i = 0; i < count; i++) {
            double angle = (Math.PI * 2.0 * i) / Math.max(1, count);
            double r = radius * (0.82 + (i % 3) * 0.09);
            double y = heightBase + (i % 8) * heightStep;
            spawn(world, particle, origin.getX() + Math.cos(angle) * r,
                origin.getY() + y, origin.getZ() + Math.sin(angle) * r);
        }
    }

    private void spawnContinuous(Player player, String suitId, int step) {
        FileConfiguration particles = plugin.getModelManager().getParticleConfig(suitId);
        ConfigurationSection continuous = particles.getConfigurationSection("continuous");
        if (continuous == null) return;
        Location origin = player.getLocation();
        World world = origin.getWorld();
        if (world == null) return;
        double phase = step * 0.34;
        spawnOrbitGroup(world, origin, continuous.getConfigurationSection("snowflake"), phase, 1.0);
        spawnOrbitGroup(world, origin, continuous.getConfigurationSection("gold"), -phase * 1.18, 0.86);
    }

    private void spawnOrbitGroup(World world, Location origin, ConfigurationSection section,
                                 double phase, double radiusMultiplier) {
        if (section == null) return;
        Particle particle = resolveParticle(section.getString("particle", "SNOWFLAKE"));
        if (particle == null) return;
        int count = Math.max(0, Math.min(64, section.getInt("count", 6)));
        double radius = section.getDouble("radius", RING_RADIUS) * radiusMultiplier;
        double heightBase = section.getDouble("height-base", 0.4);
        double heightStep = section.getDouble("height-step", 0.4);
        for (int i = 0; i < count; i++) {
            double angle = phase + (Math.PI * 2.0 * i / Math.max(1, count));
            double y = heightBase + (i % 3) * heightStep;
            spawn(world, particle, origin.getX() + Math.cos(angle) * radius,
                origin.getY() + y, origin.getZ() + Math.sin(angle) * radius);
        }
    }

    private Particle resolveParticle(String name) {
        try { return Particle.valueOf(name.toUpperCase(java.util.Locale.ROOT)); }
        catch (IllegalArgumentException ex) {
            plugin.getLogger().warning("Unknown particle in suit particle config: " + name);
            return null;
        }
    }

    private void spawn(World world, Particle particle, double x, double y, double z) {
        world.spawnParticle(particle, new Location(world, x, y, z), 1, 0, 0, 0, 0, null, true);
    }

    private void stop(UUID uuid) {
        BukkitTask task = activeTasks.remove(uuid);
        if (task != null) task.cancel();
        animationSteps.remove(uuid);
        activeSuit.remove(uuid);
    }
}
