package com.example.christmassuit.renderer;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMovement;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.papermc.paper.event.player.PlayerTrackEntityEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.logging.Level;

/**
 * Creates client-only passenger relationships for ChristmasSuit Display entities.
 *
 * 0.0.1-beta keeps Paper's PlayerTrackEntityEvent as the authoritative tracker lifecycle hook.
 * The event is delivered when a viewer begins tracking an entity; attachment is scheduled
 * for the next tick so the entity spawn packet is already in that viewer's outbound stream.
 * The packet SPAWN_ENTITY hook remains as a secondary path, while bounded forced
 * reconciliations cover the wearer's own client during dimension changes.
 *
 * No ChristmasSuit Display is ever added as a real Bukkit passenger, so teleport APIs do
 * not see a passenger on the server-side Player.
 */
public final class VirtualPassengerPacketBridge implements PacketListener, Listener {
    private final Plugin plugin;

    /** Current Display entities owned by each wearer; accessed on the server thread. */
    private final Map<UUID, List<Display>> displaysByOwner = new ConcurrentHashMap<>();

    /** Network player entity ID -> wearer UUID. */
    private final ConcurrentMap<Integer, UUID> ownerByPlayerEntityId = new ConcurrentHashMap<>();

    /** Display entity ID -> wearer UUID. */
    private final ConcurrentMap<Integer, UUID> ownerByDisplayEntityId = new ConcurrentHashMap<>();

    /** Wearer UUID -> viewer UUID -> current virtual passenger IDs. */
    private final ConcurrentMap<UUID, ConcurrentMap<UUID, int[]>> virtualPassengersByViewer = new ConcurrentHashMap<>();

    /** Display IDs attached virtually for each client; controls movement-packet suppression. */
    private final ConcurrentMap<UUID, Set<Integer>> attachedDisplayIdsByViewer = new ConcurrentHashMap<>();

    private PacketListenerCommon registeredListener;

    public VirtualPassengerPacketBridge(Plugin plugin) {
        this.plugin = plugin;
    }

    public void register() {
        if (registeredListener != null) return;
        registeredListener = PacketEvents.getAPI().getEventManager()
            .registerListener(this, PacketListenerPriority.HIGHEST);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.getLogger().info("PacketEvents virtual passenger bridge and Paper entity-tracking hook registered.");
    }

    /** Register a wearer's Display nodes. Called on the server thread after spawning. */
    public void registerOwner(Player owner, Collection<Display> displays) {
        UUID ownerId = owner.getUniqueId();
        unregisterOwner(ownerId, owner, true);

        List<Display> snapshot = displays.stream().filter(Display::isValid).toList();
        if (snapshot.isEmpty()) return;

        displaysByOwner.put(ownerId, snapshot);
        ownerByPlayerEntityId.put(owner.getEntityId(), ownerId);
        for (Display display : snapshot) {
            ownerByDisplayEntityId.put(display.getEntityId(), ownerId);
        }
        virtualPassengersByViewer.put(ownerId, new ConcurrentHashMap<>());

        debug("register owner=" + owner.getName() + " world=" + owner.getWorld().getName()
            + " playerEntityId=" + owner.getEntityId() + " displayIds=" + ids(snapshot));
        scheduleOwnerResynchronization(ownerId);
    }

    /**
     * Entity tracking event is more reliable than inferring a viewer from a later
     * getTrackedBy() poll. Do not spawn/remove/teleport entities inside this event;
     * schedule the packet attachment for the next tick instead.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerTrackEntity(PlayerTrackEntityEvent event) {
        Player viewer = event.getPlayer();
        Entity tracked = event.getEntity();

        UUID displayOwnerId = ownerByDisplayEntityId.get(tracked.getEntityId());
        if (displayOwnerId != null && tracked instanceof Display) {
            debug("Paper track event viewer=" + viewer.getName() + " displayId="
                + tracked.getEntityId() + " owner=" + displayOwnerId);
            scheduleViewerAttachment(displayOwnerId, viewer.getUniqueId());
            return;
        }

        // When the wearer itself enters a viewer's tracking set, retry after its player
        // spawn is sent. This handles the case where Display tracking begins first.
        if (tracked instanceof Player trackedOwner && displaysByOwner.containsKey(trackedOwner.getUniqueId())) {
            debug("Paper owner-track event viewer=" + viewer.getName() + " owner=" + trackedOwner.getName()
                + " ownerEntityId=" + trackedOwner.getEntityId());
            scheduleViewerAttachment(trackedOwner.getUniqueId(), viewer.getUniqueId());
        }
    }

    private void scheduleOwnerResynchronization(UUID ownerId) {
        // A dimension transition resets client entity/passenger state. Re-send the
        // complete attachment more than once in case the first destination-world
        // tracker/spawn sequence is still being established.
        for (long delay : new long[] {1L, 2L, 4L, 8L, 16L, 24L, 40L, 60L}) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                Player owner = Bukkit.getPlayer(ownerId);
                if (owner != null && owner.isOnline()) synchronizeOwner(owner, true);
            }, delay);
        }
    }

    /** Reconcile current attachment state without forcing an identical packet. */
    public void synchronizeOwner(Player owner) {
        synchronizeOwner(owner, false);
    }

    private void synchronizeOwner(Player owner, boolean force) {
        UUID ownerId = owner.getUniqueId();
        List<Display> displays = displaysByOwner.get(ownerId);
        if (displays == null || displays.isEmpty() || !owner.isOnline()) return;

        ConcurrentMap<UUID, int[]> viewerCache = virtualPassengersByViewer.computeIfAbsent(
            ownerId, ignored -> new ConcurrentHashMap<>());

        Set<Player> candidates = new LinkedHashSet<>();
        candidates.add(owner);
        candidates.addAll(owner.getTrackedBy());
        for (Display display : displays) {
            if (display.isValid()) candidates.addAll(display.getTrackedBy());
        }
        for (UUID cachedViewerId : viewerCache.keySet()) {
            Player cachedViewer = Bukkit.getPlayer(cachedViewerId);
            if (cachedViewer != null) candidates.add(cachedViewer);
        }

        for (Player viewer : candidates) {
            if (viewer == null) continue;
            UUID viewerId = viewer.getUniqueId();
            if (!viewer.isOnline() || viewer.getWorld() != owner.getWorld()
                || (!viewer.equals(owner) && !owner.isTrackedBy(viewer))) {
                clearViewer(owner, viewer, viewerCache);
                continue;
            }

            int[] desiredVirtualIds = getVisibleDisplayIds(owner, viewer, displays);
            reconcileViewer(owner, viewer, viewerCache, desiredVirtualIds, force);
        }
    }

    private int[] getVisibleDisplayIds(Player owner, Player viewer, List<Display> displays) {
        List<Integer> visible = new ArrayList<>();
        for (Display display : displays) {
            if (!display.isValid() || display.getWorld() != owner.getWorld()) continue;
            // The owner's own client is always included. For other viewers, only include
            // a Display after Paper confirms it is in that viewer's tracking set.
            if (viewer.equals(owner) || display.isTrackedBy(viewer)) {
                visible.add(display.getEntityId());
            }
        }
        return visible.stream().mapToInt(Integer::intValue).toArray();
    }

    private void reconcileViewer(Player owner, Player viewer,
                                 ConcurrentMap<UUID, int[]> viewerCache,
                                 int[] desired, boolean force) {
        UUID viewerId = viewer.getUniqueId();
        int[] previous = viewerCache.get(viewerId);

        if (desired.length == 0) {
            if (previous != null && previous.length > 0) {
                sendPassengerPacket(owner, viewer, new int[0]);
                updateViewerAttachments(viewerId, previous, new int[0]);
            }
            viewerCache.remove(viewerId);
            return;
        }

        if (!force && Arrays.equals(previous, desired)) return;
        sendPassengerPacket(owner, viewer, desired);
        updateViewerAttachments(viewerId, previous, desired);
        viewerCache.put(viewerId, desired);
        debug("attached wearer=" + owner.getName() + " viewer=" + viewer.getName()
            + " vehicleId=" + owner.getEntityId() + " passengerIds=" + Arrays.toString(desired)
            + " force=" + force);
    }

    private void scheduleViewerAttachment(UUID ownerId, UUID viewerId) {
        Bukkit.getScheduler().runTaskLater(plugin,
            () -> attachViewer(ownerId, viewerId, 0), 1L);
    }

    private void attachViewer(UUID ownerId, UUID viewerId, int attempt) {
        Player owner = Bukkit.getPlayer(ownerId);
        Player viewer = Bukkit.getPlayer(viewerId);
        if (owner == null || viewer == null || !owner.isOnline() || !viewer.isOnline()) return;
        if (owner.getWorld() != viewer.getWorld()) return;

        List<Display> displays = displaysByOwner.get(ownerId);
        if (displays == null || displays.isEmpty()) return;

        boolean ownerKnownToViewer = viewer.equals(owner) || owner.isTrackedBy(viewer);
        int[] desired = getVisibleDisplayIds(owner, viewer, displays);
        boolean allExpectedVisible = desired.length > 0 && (viewer.equals(owner)
            || desired.length == displays.stream().filter(Display::isValid).count());

        if (!ownerKnownToViewer || !allExpectedVisible) {
            if (attempt < 30) {
                Bukkit.getScheduler().runTaskLater(plugin,
                    () -> attachViewer(ownerId, viewerId, attempt + 1), 1L);
            } else {
                debug("attachment retry exhausted wearer=" + owner.getName() + " viewer=" + viewer.getName()
                    + " ownerTracked=" + ownerKnownToViewer + " visibleDisplayIds=" + Arrays.toString(desired)
                    + " displayCount=" + displays.size());
            }
            return;
        }

        ConcurrentMap<UUID, int[]> viewerCache = virtualPassengersByViewer.computeIfAbsent(
            ownerId, ignored -> new ConcurrentHashMap<>());
        // Force the packet on tracker events: the client's dimension transition may have
        // cleared passenger state even when the server-side cache still has the same IDs.
        reconcileViewer(owner, viewer, viewerCache, desired, true);
    }

    /** SPAWN_ENTITY remains a fallback for packet paths where Paper's track event is unavailable. */
    private void scheduleSpawnAttachment(UUID ownerId, UUID viewerId, int displayId) {
        Bukkit.getScheduler().runTaskLater(plugin,
            () -> attachViewer(ownerId, viewerId, 0), 1L);
    }

    public void unregisterOwner(UUID ownerId, Player owner, boolean sendDetach) {
        // Skin refreshes and lifecycle rebuilds may replace the owning Player entity
        // mapping. Remove every old mapping before a new Display set is registered.
        ownerByPlayerEntityId.entrySet().removeIf(entry -> entry.getValue().equals(ownerId));
        List<Display> removedDisplays = displaysByOwner.remove(ownerId);
        if (removedDisplays != null) {
            for (Display display : removedDisplays) {
                ownerByDisplayEntityId.remove(display.getEntityId(), ownerId);
            }
        }

        ConcurrentMap<UUID, int[]> previousViewers = virtualPassengersByViewer.remove(ownerId);
        if (previousViewers != null) {
            for (Map.Entry<UUID, int[]> entry : previousViewers.entrySet()) {
                UUID viewerId = entry.getKey();
                Player viewer = Bukkit.getPlayer(viewerId);
                if (sendDetach && owner != null && viewer != null && viewer.isOnline()
                    && owner.getWorld() == viewer.getWorld()) {
                    sendPassengerPacket(owner, viewer, new int[0]);
                }
                updateViewerAttachments(viewerId, entry.getValue(), new int[0]);
            }
        }
        ownerByPlayerEntityId.entrySet().removeIf(entry -> entry.getValue().equals(ownerId));
    }

    public void unregisterOwner(UUID ownerId, Player owner) {
        unregisterOwner(ownerId, owner, true);
    }

    /** Force a passenger packet reconciliation after an external player-profile refresh. */
    public void forceResynchronizeOwner(Player owner) {
        if (owner != null && owner.isOnline()) synchronizeOwner(owner, true);
    }

    private void clearViewer(Player owner, Player viewer, ConcurrentMap<UUID, int[]> viewerCache) {
        int[] previous = viewerCache.remove(viewer.getUniqueId());
        if (previous != null && previous.length > 0) {
            if (viewer.isOnline() && owner.getWorld() == viewer.getWorld()) {
                sendPassengerPacket(owner, viewer, new int[0]);
            }
            updateViewerAttachments(viewer.getUniqueId(), previous, new int[0]);
        }
    }

    private void updateViewerAttachments(UUID viewerId, int[] previous, int[] desired) {
        Set<Integer> attached = attachedDisplayIdsByViewer.computeIfAbsent(
            viewerId, ignored -> ConcurrentHashMap.newKeySet());
        if (previous != null) {
            for (int value : previous) attached.remove(value);
        }
        for (int value : desired) attached.add(value);
        if (attached.isEmpty()) attachedDisplayIdsByViewer.remove(viewerId, attached);
    }

    private void sendPassengerPacket(Player owner, Player viewer, int[] virtualIds) {
        if (owner.getWorld() != viewer.getWorld() || !viewer.isOnline()) return;
        LinkedHashSet<Integer> combined = new LinkedHashSet<>();
        for (Entity passenger : owner.getPassengers()) {
            if (passenger != null && passenger.isValid()) combined.add(passenger.getEntityId());
        }
        for (int entityId : virtualIds) combined.add(entityId);
        int[] passengerIds = combined.stream().mapToInt(Integer::intValue).toArray();
        PacketEvents.getAPI().getPlayerManager().sendPacketSilently(
            viewer,
            new WrapperPlayServerSetPassengers(owner.getEntityId(), passengerIds)
        );
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        try {
            if (event.getPacketType() == PacketType.Play.Server.SET_PASSENGERS) {
                injectVirtualPassengers(event);
                return;
            }

            if (event.getPacketType() == PacketType.Play.Server.SPAWN_ENTITY) {
                int displayId = new WrapperPlayServerSpawnEntity(event).getEntityId();
                UUID ownerId = ownerByDisplayEntityId.get(displayId);
                Object packetViewer = event.getPlayer();
                if (ownerId != null && packetViewer instanceof Player viewer) {
                    scheduleSpawnAttachment(ownerId, viewer.getUniqueId(), displayId);
                }
                return;
            }

            int movedEntityId = getMovedEntityId(event);
            Object packetViewer = event.getPlayer();
            if (movedEntityId != Integer.MIN_VALUE && packetViewer instanceof Player viewer) {
                Set<Integer> attached = attachedDisplayIdsByViewer.get(viewer.getUniqueId());
                if (attached != null && attached.contains(movedEntityId)) event.setCancelled(true);
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.WARNING, "PacketEvents virtual passenger handler failed safely.", ex);
        }
    }

    private void injectVirtualPassengers(PacketSendEvent event) {
        Object packetViewer = event.getPlayer();
        if (!(packetViewer instanceof Player viewer)) return;

        WrapperPlayServerSetPassengers packet = new WrapperPlayServerSetPassengers(event);
        UUID ownerId = ownerByPlayerEntityId.get(packet.getEntityId());
        if (ownerId == null) return;

        Map<UUID, int[]> byViewer = virtualPassengersByViewer.get(ownerId);
        if (byViewer == null) return;
        int[] virtualIds = byViewer.get(viewer.getUniqueId());
        if (virtualIds == null || virtualIds.length == 0) return;

        LinkedHashSet<Integer> combined = new LinkedHashSet<>();
        for (int passengerId : packet.getPassengers()) combined.add(passengerId);
        for (int passengerId : virtualIds) combined.add(passengerId);
        packet.setPassengers(combined.stream().mapToInt(Integer::intValue).toArray());
        event.markForReEncode(true);
    }

    private int getMovedEntityId(PacketSendEvent event) {
        if (event.getPacketType() == PacketType.Play.Server.ENTITY_POSITION_SYNC) {
            return new WrapperPlayServerEntityPositionSync(event).getId();
        }
        if (event.getPacketType() == PacketType.Play.Server.ENTITY_RELATIVE_MOVE) {
            return new WrapperPlayServerEntityRelativeMove(event).getEntityId();
        }
        if (event.getPacketType() == PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION) {
            return new WrapperPlayServerEntityRelativeMoveAndRotation(event).getEntityId();
        }
        if (event.getPacketType() == PacketType.Play.Server.ENTITY_MOVEMENT) {
            return new WrapperPlayServerEntityMovement(event).getEntityId();
        }
        if (event.getPacketType() == PacketType.Play.Server.ENTITY_TELEPORT) {
            return new WrapperPlayServerEntityTeleport(event).getEntityId();
        }
        if (event.getPacketType() == PacketType.Play.Server.ENTITY_ROTATION) {
            return new WrapperPlayServerEntityRotation(event).getEntityId();
        }
        if (event.getPacketType() == PacketType.Play.Server.ENTITY_HEAD_LOOK) {
            return new WrapperPlayServerEntityHeadLook(event).getEntityId();
        }
        return Integer.MIN_VALUE;
    }

    public String describeOwner(Player owner) {
        UUID ownerId = owner.getUniqueId();
        List<Display> displays = displaysByOwner.getOrDefault(ownerId, List.of());
        Map<UUID, int[]> viewers = virtualPassengersByViewer.get(ownerId);
        int[] selfIds = viewers == null ? null : viewers.get(ownerId);
        long trackedSelf = displays.stream().filter(Display::isValid).filter(d -> d.isTrackedBy(owner)).count();
        return "virtualDisplays=" + displays.stream().filter(Display::isValid).count()
            + ", selfPassengerIds=" + Arrays.toString(selfIds == null ? new int[0] : selfIds)
            + ", displayTrackedBySelf=" + trackedSelf
            + ", serverPassengerCount=" + owner.getPassengers().size()
            + ", playerEntityId=" + owner.getEntityId()
            + ", virtualViewerCount=" + (viewers == null ? 0 : viewers.size());
    }

    private void debug(String message) {
        if (plugin.getConfig().getBoolean("debug.virtual-passengers", true)) {
            plugin.getLogger().info("[VirtualPassenger] " + message);
        }
    }

    private static String ids(List<Display> displays) {
        return displays.stream().filter(Display::isValid).map(d -> Integer.toString(d.getEntityId()))
            .toList().toString();
    }

    public void shutdown() {
        displaysByOwner.clear();
        ownerByPlayerEntityId.clear();
        ownerByDisplayEntityId.clear();
        virtualPassengersByViewer.clear();
        attachedDisplayIdsByViewer.clear();
        if (registeredListener != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(registeredListener);
            registeredListener = null;
        }
        org.bukkit.event.HandlerList.unregisterAll(this);
    }
}
