package com.example.christmassuit.renderer;

import com.example.christmassuit.ChristmasSuitPlugin;
import com.example.christmassuit.model.AccessoryDefinition;
import com.example.christmassuit.equipment.WearablePart;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Virtual-passenger / transformation-rotation renderer.
 *
 * Each Display is represented as a client-side passenger through PacketEvents. The
 * server-side Player has no ChristmasSuit passengers, so third-party cross-world
 * teleport APIs are not blocked by Bukkit/Paper passenger validation. The server
 * maintains Display tracking positions, while movement packets are suppressed.
 *
 * Important Minecraft 26.3 detail: Entity.positionRider() updates passenger position;
 * it does not automatically copy the vehicle's rotation to the passenger. Therefore
 * each Display is spawned with yaw/pitch 0, and its local Transformation explicitly
 * includes the correct body or head orientation. Only transformations are refreshed
 * when the corresponding yaw/pitch changes; position remains client-linked through packets.
 *
 * HAT/BACK coordinates are loaded from model/<suit-id>/model.yml. SHOULDER model
 * nodes use the fixed shoulder-local anchor stored with that accessory model package.
 */
public final class NativeDisplayRenderer {
    private static final float ROTATION_EPSILON = 0.10F;

    private final ChristmasSuitPlugin plugin;
    private final Map<UUID, EnumMap<WearablePart, List<DisplayBinding>>> active = new HashMap<>();
    private final Map<UUID, RotationSnapshot> lastRotations = new HashMap<>();
    private final VirtualPassengerPacketBridge packetBridge;
    private BukkitTask syncTask;

    public NativeDisplayRenderer(ChristmasSuitPlugin plugin, VirtualPassengerPacketBridge packetBridge) {
        this.plugin = plugin;
        this.packetBridge = packetBridge;
    }

    /**
     * Keeps each ordinary Display entity server-side near its owner so entity tracking
     * remains active. PacketEvents suppresses those independent position packets; the
     * client positions the Display using the virtual passenger relationship instead.
     */
    public void start() {
        if (syncTask != null) return;
        long interval = Math.max(1L, Math.min(20L, plugin.getConfig().getLong("physics.sync-interval-ticks", 1L)));
        syncTask = Bukkit.getScheduler().runTaskTimer(plugin, this::synchronizeVirtualPassengers, 1L, interval);
    }

    public void restartSyncTask() {
        if (syncTask != null) {
            syncTask.cancel();
            syncTask = null;
        }
        start();
    }

    private void synchronizeVirtualPassengers() {
        for (UUID playerId : new ArrayList<>(active.keySet())) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline()) {
                removePlayer(playerId);
                continue;
            }

            Location target = player.getLocation().clone();
            target.setYaw(0.0F);
            target.setPitch(0.0F);
            boolean rebuild = false;
            EnumMap<WearablePart, List<DisplayBinding>> parts = active.get(playerId);
            if (parts == null) continue;

            for (List<DisplayBinding> bindings : parts.values()) {
                for (DisplayBinding binding : bindings) {
                    Display display = binding.display();
                    if (!display.isValid() || display.getWorld() != player.getWorld()) {
                        rebuild = true;
                        break;
                    }
                    double epsilon = Math.max(0.0, plugin.getConfig().getDouble("physics.position-epsilon", 0.001));
                    if (display.getLocation().distanceSquared(target) > epsilon * epsilon) {
                        if (!display.teleport(target)) {
                            rebuild = true;
                            break;
                        }
                    }
                }
                if (rebuild) break;
            }

            if (rebuild) {
                refreshPlayer(player);
                continue;
            }
            packetBridge.synchronizeOwner(player);
        }
    }

    public void refreshPlayer(Player player) {
        removePlayer(player.getUniqueId());
        // Accessory ownership/equipment is model-package based. A player may own many
        // accessories, but only one item per body part is rendered at a time.
        plugin.getCollectionManager().get(player.getUniqueId());
        EnumMap<WearablePart, List<DisplayBinding>> playerDisplays = new EnumMap<>(WearablePart.class);
        RotationSnapshot rotation = snapshot(player);

        for (WearablePart part : WearablePart.values()) {
            String accessoryId = plugin.getCollectionManager().equipped(player.getUniqueId(), part);
            if (accessoryId == null) continue;
            AccessoryDefinition definition = plugin.getModelManager().getAccessory(accessoryId);
            if (definition == null) {
                plugin.getLogger().warning("Equipped accessory is missing from model packages: " + accessoryId);
                continue;
            }
            List<DisplayBinding> created = spawnPart(player, part, rotation, definition);
            if (!created.isEmpty()) playerDisplays.put(part, created);
        }
        if (!playerDisplays.isEmpty()) {
            active.put(player.getUniqueId(), playerDisplays);
            lastRotations.put(player.getUniqueId(), rotation);
            List<Display> allDisplays = playerDisplays.values().stream()
                .flatMap(List::stream)
                .map(DisplayBinding::display)
                .toList();
            packetBridge.registerOwner(player, allDisplays);
        }
    }

    public void refreshAllOnline() {
        for (Player player : Bukkit.getOnlinePlayers()) refreshPlayer(player);
    }

    /** Re-send current virtual passenger attachments without respawning display entities. */
    public void resynchronizeAttachments(Player player) {
        packetBridge.forceResynchronizeOwner(player);
    }

    /**
     * PlayerMoveEvent invokes this for movement and look changes. Client position is
     * handled by the virtual passenger system; only changed body/head rotations update transforms.
     */
    public void updatePlayerRotation(Player player) {
        UUID playerId = player.getUniqueId();
        EnumMap<WearablePart, List<DisplayBinding>> parts = active.get(playerId);
        if (parts == null || parts.isEmpty()) return;

        RotationSnapshot current = snapshot(player);
        RotationSnapshot previous = lastRotations.get(playerId);
        if (previous == null || previous.world() != current.world()) {
            refreshPlayer(player);
            return;
        }

        boolean bodyChanged = angleDifference(previous.bodyYaw(), current.bodyYaw()) > ROTATION_EPSILON;
        boolean headChanged = angleDifference(previous.headYaw(), current.headYaw()) > ROTATION_EPSILON
            || Math.abs(previous.headPitch() - current.headPitch()) > ROTATION_EPSILON;
        if (!bodyChanged && !headChanged) return;

        for (Map.Entry<WearablePart, List<DisplayBinding>> entry : parts.entrySet()) {
            WearablePart part = entry.getKey();
            boolean shouldUpdate = part == WearablePart.HAT ? headChanged : bodyChanged;
            if (!shouldUpdate) continue;

            for (DisplayBinding binding : entry.getValue()) {
                if (!binding.display().isValid()) {
                    refreshPlayer(player);
                    return;
                }
                binding.display().setTransformation(createTransformation(
                    binding.node(), binding.adjustment(), binding.anchor(), part, current));
            }
        }
        lastRotations.put(playerId, current);
    }

    public void removePlayer(UUID playerId) {
        Player owner = Bukkit.getPlayer(playerId);
        packetBridge.unregisterOwner(playerId, owner, true);
        EnumMap<WearablePart, List<DisplayBinding>> previous = active.remove(playerId);
        lastRotations.remove(playerId);
        if (previous == null) return;
        for (List<DisplayBinding> bindings : previous.values()) {
            for (DisplayBinding binding : bindings) removeDisplay(binding.display());
        }
    }

    public void shutdown() {
        if (syncTask != null) {
            syncTask.cancel();
            syncTask = null;
        }
        for (UUID playerId : new ArrayList<>(active.keySet())) removePlayer(playerId);
    }

    public int getPlayerDisplayCount(UUID playerId) {
        EnumMap<WearablePart, List<DisplayBinding>> parts = active.get(playerId);
        return parts == null ? 0 : parts.values().stream().mapToInt(List::size).sum();
    }

    public int getPlayerPartDisplayCount(UUID playerId, WearablePart part) {
        EnumMap<WearablePart, List<DisplayBinding>> parts = active.get(playerId);
        return parts == null || parts.get(part) == null ? 0 : parts.get(part).size();
    }

    public int getTotalDisplayCount() {
        return active.values().stream().flatMap(map -> map.values().stream()).mapToInt(List::size).sum();
    }

    public String getVirtualPassengerDiagnostic(Player player) {
        return packetBridge.describeOwner(player);
    }

    private List<DisplayBinding> spawnPart(Player player, WearablePart part, RotationSnapshot rotation,
                                               AccessoryDefinition definition) {
        ConfigurationSection modelSection = definition.modelSection();
        List<ModelNode> nodes = readNodes(definition);
        PartAdjustment adjustment = readAdjustment(modelSection);
        ShoulderAnchor anchor = readAnchor(modelSection);
        List<DisplayBinding> created = new ArrayList<>();
        World world = player.getWorld();
        Location spawnAt = player.getLocation().clone();
        // The virtual Passenger relationship follows the player; keep the Display's own entity yaw
        // at zero so all body/head orientation is applied once through Transformation.
        spawnAt.setYaw(0.0F);
        spawnAt.setPitch(0.0F);

        for (int index = 0; index < nodes.size(); index++) {
            ModelNode node = nodes.get(index);
            Display display = null;
            try {
                display = createDisplay(world, spawnAt, node, part, index);
                display.setTransformation(createTransformation(node, adjustment, anchor, part, rotation));
                // Do NOT add this Display as a real Bukkit passenger. The packet bridge
                // creates a client-only SET_PASSENGERS relationship, so teleport APIs
                // never see ChristmasSuit passengers on the server-side Player.
                created.add(new DisplayBinding(display, node, adjustment, anchor, part, index));
            } catch (RuntimeException ex) {
                if (display != null && display.isValid()) display.remove();
                plugin.getLogger().log(Level.WARNING,
                    "Could not create " + part.id() + " node " + index + " for " + player.getName(), ex);
            }
        }
        return created;
    }

    private Display createDisplay(World world, Location location, ModelNode node, WearablePart part, int index) {
        if (node.kind() == ModelNode.Kind.BLOCK) {
            if (!node.material().isBlock()) throw new IllegalArgumentException(node.material() + " is not a block");
            BlockData data = Bukkit.createBlockData(node.material());
            return world.spawn(location, BlockDisplay.class, display -> {
                configureDisplay(display, part, index);
                display.setBlock(data);
            });
        }
        if (!node.material().isItem()) throw new IllegalArgumentException(node.material() + " is not an item");
        return world.spawn(location, ItemDisplay.class, display -> {
            configureDisplay(display, part, index);
            display.setItemStack(new ItemStack(node.material()));
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
        });
    }

    private void configureDisplay(Display display, WearablePart part, int index) {
        display.setPersistent(false);
        display.setGravity(false);
        display.setInvulnerable(true);
        display.setSilent(true);
        display.setCustomNameVisible(false);
        display.setBillboard(Display.Billboard.FIXED);
        display.setViewRange((float) plugin.getConfig().getDouble("renderer.view-range", 1.0));
        if (!plugin.getConfig().getBoolean("renderer.shadow", false)) {
            display.setShadowRadius(0.0F);
            display.setShadowStrength(0.0F);
        }
        // Transformations are interpolated. Client entity position is passenger-driven; server tracking is maintained by the renderer tick.
        int interpolation = clampDuration(plugin.getConfig().getInt("renderer.rotation-interpolation-duration", 1));
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(interpolation);
        display.addScoreboardTag("christmassuit_display");
        display.addScoreboardTag("christmassuit_" + part.id());
        display.addScoreboardTag("christmassuit_node_" + index);
    }

    private Transformation createTransformation(ModelNode node, PartAdjustment adjustment,
                                                ShoulderAnchor anchor, WearablePart part, RotationSnapshot rotation) {
        Vector3f partScale = new Vector3f((float) adjustment.sx(), (float) adjustment.sy(), (float) adjustment.sz());
        Quaternionf partRotation = new Quaternionf().rotationXYZ(
            (float) Math.toRadians(adjustment.rx()),
            (float) Math.toRadians(adjustment.ry()),
            (float) Math.toRadians(adjustment.rz()));

        Vector3f localCenter = new Vector3f((float) node.x(), (float) node.y(), (float) node.z()).mul(partScale);
        partRotation.transform(localCenter);

        // SHOULDER uses a dedicated fixed local anchor inspired by the vanilla
        // parrot-on-shoulder placement concept. It is a body-local point relative
        // to the existing Passenger anchor, not a per-tick world-position update.
        // The GUI adjustment remains a small offset from this fixed shoulder point.
        if (part == WearablePart.SHOULDER) {
            anchor.addTo(localCenter);
        }
        localCenter.add((float) adjustment.x(), (float) adjustment.y(), (float) adjustment.z());

        // All models remain local to the same Passenger anchor. HAT follows head
        // orientation; SHOULDER and BACK use body orientation. The shoulder anchor
        // is rotated with the body, just like a fixed point on the player model.
        Quaternionf facing = part == WearablePart.HAT
            ? new Quaternionf().rotationY((float) Math.toRadians(-rotation.headYaw()))
                .mul(new Quaternionf().rotationX((float) Math.toRadians(rotation.headPitch())))
            : new Quaternionf().rotationY((float) Math.toRadians(-rotation.bodyYaw()));
        facing.transform(localCenter);

        Vector3f scale = new Vector3f(
            (float) (node.sx() * adjustment.sx()),
            (float) (node.sy() * adjustment.sy()),
            (float) (node.sz() * adjustment.sz()));
        Quaternionf nodeRotation = new Quaternionf().rotationXYZ(
            (float) Math.toRadians(node.rx()),
            (float) Math.toRadians(node.ry()),
            (float) Math.toRadians(node.rz()));
        Quaternionf finalRotation = new Quaternionf(facing).mul(partRotation).mul(nodeRotation);

        Vector3f translation = new Vector3f(localCenter);
        if (node.kind() == ModelNode.Kind.BLOCK) {
            Vector3f halfBlock = new Vector3f(scale).mul(0.5F);
            finalRotation.transform(halfBlock);
            translation.sub(halfBlock);
        }
        return new Transformation(translation, finalRotation, scale, new Quaternionf());
    }

    private void removeDisplay(Display display) {
        if (display == null || !display.isValid()) return;
        display.remove();
    }

    private RotationSnapshot snapshot(Player player) {
        Location location = player.getLocation();
        return new RotationSnapshot(player.getWorld(), player.getBodyYaw(), location.getYaw(), location.getPitch());
    }

    private List<ModelNode> readNodes(AccessoryDefinition definition) {
        List<Map<?, ?>> rawNodes = definition.modelSection().getMapList("nodes");
        List<ModelNode> nodes = new ArrayList<>();
        for (int i = 0; i < rawNodes.size(); i++) {
            Map<?, ?> raw = rawNodes.get(i);
            try {
                String kindName = string(raw, "kind", "BLOCK").toUpperCase();
                ModelNode.Kind kind = ModelNode.Kind.valueOf(kindName);
                String materialName = string(raw, "material", "AIR");
                Material material = Material.matchMaterial(materialName);
                if (material == null || material.isAir()) throw new IllegalArgumentException("Unknown or AIR material: " + materialName);
                if (kind == ModelNode.Kind.BLOCK && !material.isBlock()) throw new IllegalArgumentException(materialName + " is not a block");
                if (kind == ModelNode.Kind.ITEM && !material.isItem()) throw new IllegalArgumentException(materialName + " is not an item");
                nodes.add(new ModelNode(kind, material,
                    number(raw, "x", 0), number(raw, "y", 0), number(raw, "z", 0),
                    positive(number(raw, "sx", 1), "sx"),
                    positive(number(raw, "sy", 1), "sy"),
                    positive(number(raw, "sz", 1), "sz"),
                    number(raw, "rx", 0), number(raw, "ry", 0), number(raw, "rz", 0)));
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Skipping invalid node " + i + " in accessory "
                    + definition.fullId() + ": " + ex.getMessage());
            }
        }
        return nodes;
    }

    private PartAdjustment readAdjustment(ConfigurationSection modelSection) {
        String path = "adjustment.";
        return new PartAdjustment(
            modelSection.getDouble(path + "position.x", 0),
            modelSection.getDouble(path + "position.y", 0),
            modelSection.getDouble(path + "position.z", 0),
            modelSection.getDouble(path + "rotation.x", 0),
            modelSection.getDouble(path + "rotation.y", 0),
            modelSection.getDouble(path + "rotation.z", 0),
            positive(modelSection.getDouble(path + "scale.x", 1), "adjustment.scale.x"),
            positive(modelSection.getDouble(path + "scale.y", 1), "adjustment.scale.y"),
            positive(modelSection.getDouble(path + "scale.z", 1), "adjustment.scale.z"));
    }

    private ShoulderAnchor readAnchor(ConfigurationSection modelSection) {
        return new ShoulderAnchor(
            modelSection.getDouble("anchor.position.x", ShoulderAnchor.DEFAULT_X),
            modelSection.getDouble("anchor.position.y", ShoulderAnchor.DEFAULT_Y),
            modelSection.getDouble("anchor.position.z", ShoulderAnchor.DEFAULT_Z));
    }

    private static String string(Map<?, ?> map, String key, String fallback) {
        Object value = map.get(key);
        return value == null ? fallback : value.toString();
    }

    private static double number(Map<?, ?> map, String key, double fallback) {
        Object value = map.get(key);
        if (value instanceof Number n) return n.doubleValue();
        return value == null ? fallback : Double.parseDouble(value.toString());
    }

    private static double positive(double value, String key) {
        if (!Double.isFinite(value) || value <= 0) throw new IllegalArgumentException(key + " must be finite and > 0");
        return value;
    }

    private static int clampDuration(int duration) { return Math.max(0, Math.min(59, duration)); }

    private static float angleDifference(float a, float b) {
        float wrapped = (a - b) % 360.0F;
        if (wrapped >= 180.0F) wrapped -= 360.0F;
        if (wrapped < -180.0F) wrapped += 360.0F;
        return Math.abs(wrapped);
    }

    private record DisplayBinding(Display display, ModelNode node, PartAdjustment adjustment,
                                  ShoulderAnchor anchor, WearablePart part, int index) { }
    private record RotationSnapshot(World world, float bodyYaw, float headYaw, float headPitch) { }
}
