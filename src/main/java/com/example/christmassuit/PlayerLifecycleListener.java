package com.example.christmassuit;

import com.example.christmassuit.effect.ChristmasSetEffectManager;
import com.example.christmassuit.renderer.NativeDisplayRenderer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

public final class PlayerLifecycleListener implements Listener {
    private final ChristmasSuitPlugin plugin;
    private final NativeDisplayRenderer renderer;
    private final ChristmasSetEffectManager effectManager;

    public PlayerLifecycleListener(ChristmasSuitPlugin plugin, NativeDisplayRenderer renderer,
                                   ChristmasSetEffectManager effectManager) {
        this.plugin = plugin;
        this.renderer = renderer;
        this.effectManager = effectManager;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.getCollectionManager().rememberPlayer(event.getPlayer());
        refreshLater(event.getPlayer(), 2L);
    }

    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        if (event.getTo() == null) return;
        if (event.getFrom().getWorld() != event.getTo().getWorld()) return;
        renderer.updatePlayerRotation(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        renderer.removePlayer(event.getPlayer().getUniqueId());
        effectManager.stopPlayer(event.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        renderer.removePlayer(event.getEntity().getUniqueId());
        effectManager.stopPlayer(event.getEntity());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        refreshLater(event.getPlayer(), 2L);
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (plugin.getConfig().getBoolean("debug.virtual-passengers", true)) {
            plugin.getLogger().info("[VirtualPassenger] PlayerChangedWorldEvent player=" + player.getName()
                + " from=" + event.getFrom().getName() + " to=" + player.getWorld().getName());
        }
        renderer.removePlayer(player.getUniqueId());
        effectManager.stopPlayer(player);
        refreshLater(player, 2L);
    }

    private void refreshLater(Player player, long ticks) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                renderer.refreshPlayer(player);
                effectManager.restore(player);
                if (plugin.getConfig().getBoolean("debug.virtual-passengers", true)) {
                    plugin.getLogger().info("[VirtualPassenger] lifecycle refresh player=" + player.getName()
                        + " world=" + player.getWorld().getName()
                        + " displayCount=" + renderer.getPlayerDisplayCount(player.getUniqueId())
                        + " " + renderer.getVirtualPassengerDiagnostic(player));
                }
            }
        }, ticks);
    }
}
