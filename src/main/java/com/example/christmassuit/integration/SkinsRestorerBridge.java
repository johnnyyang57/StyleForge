package com.example.christmassuit.integration;

import com.example.christmassuit.ChristmasSuitPlugin;
import com.example.christmassuit.effect.ChristmasSetEffectManager;
import com.example.christmassuit.renderer.NativeDisplayRenderer;
import net.skinsrestorer.api.SkinsRestorerProvider;
import net.skinsrestorer.api.event.SkinApplyEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

/** Rebuilds and reattaches virtual Display attachments after SkinsRestorer applies a skin. */
public final class SkinsRestorerBridge {
    private final ChristmasSuitPlugin plugin;
    private final NativeDisplayRenderer renderer;
    private final ChristmasSetEffectManager effects;
    private final ConcurrentMap<UUID, AtomicLong> generations = new ConcurrentHashMap<>();

    public SkinsRestorerBridge(ChristmasSuitPlugin plugin, NativeDisplayRenderer renderer,
                               ChristmasSetEffectManager effects) {
        this.plugin = plugin;
        this.renderer = renderer;
        this.effects = effects;
    }

    public void registerIfAvailable() {
        Plugin dependency = Bukkit.getPluginManager().getPlugin("SkinsRestorer");
        if (dependency == null || !dependency.isEnabled()) {
            plugin.getLogger().info("SkinsRestorer integration is idle (optional plugin not installed).");
            return;
        }
        try {
            var api = SkinsRestorerProvider.get();
            api.getEventBus().subscribe(plugin, SkinApplyEvent.class, event -> {
                // The API event can run asynchronously and fires while the skin applier
                // is operating. Capture only the stable UUID here; all Bukkit work is
                // deferred to the server thread after the profile refresh has settled.
                Player affected = event.getPlayer(Player.class);
                if (affected == null) return;
                UUID playerId = affected.getUniqueId();
                long generation = generations.computeIfAbsent(playerId, ignored -> new AtomicLong()).incrementAndGet();

                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (!isCurrent(playerId, generation)) return;
                    Player current = Bukkit.getPlayer(playerId);
                    if (current == null || !current.isOnline()) return;

                    // Recreate display entities once after the skin applier has had time
                    // to update the player's profile and issue its client refresh packets.
                    renderer.refreshPlayer(current);
                    effects.restore(current);
                    plugin.getLogger().fine("Rebuilt StyleForge displays after SkinsRestorer skin apply: " + current.getName());

                    // Client-side player respawn/profile packets may invalidate passenger
                    // state after the first attach. Reconcile without respawning Displays
                    // several more times, avoiding visible flicker and duplicate entities.
                    for (long delay : new long[] {2L, 5L, 10L, 20L}) {
                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            if (!isCurrent(playerId, generation)) return;
                            Player online = Bukkit.getPlayer(playerId);
                            if (online != null && online.isOnline()) renderer.resynchronizeAttachments(online);
                        }, delay);
                    }
                }, 5L);
            });
            plugin.getLogger().info("SkinsRestorer skin-apply integration registered with delayed rebuild and passenger reconciliation.");
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING,
                "SkinsRestorer is installed but its public API could not be initialized; skin refresh integration is disabled.", ex);
        }
    }

    private boolean isCurrent(UUID playerId, long generation) {
        AtomicLong current = generations.get(playerId);
        return current != null && current.get() == generation;
    }
}
