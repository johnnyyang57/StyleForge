package com.example.christmassuit.economy;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

/** Optional Vault bridge. Shop operations are disabled when no economy provider exists. */
public final class VaultEconomyHook {
    private final JavaPlugin plugin;
    private Economy economy;

    public VaultEconomyHook(JavaPlugin plugin) { this.plugin = plugin; }

    public boolean hook() {
        RegisteredServiceProvider<Economy> registration = Bukkit.getServicesManager().getRegistration(Economy.class);
        economy = registration == null ? null : registration.getProvider();
        if (economy == null) {
            plugin.getLogger().warning("No Vault Economy provider found. The plugin remains enabled, but the crate shop is unavailable.");
            return false;
        }
        plugin.getLogger().info("Vault Economy hooked: " + economy.getName());
        return true;
    }

    public boolean isAvailable() { return economy != null; }
    public Economy getProvider() { return economy; }
    public boolean withdraw(OfflinePlayer player, double amount) {
        return economy != null && amount >= 0 && economy.withdrawPlayer(player, amount).transactionSuccess();
    }
    public boolean deposit(OfflinePlayer player, double amount) {
        return economy != null && amount >= 0 && economy.depositPlayer(player, amount).transactionSuccess();
    }
    public double balance(OfflinePlayer player) {
        return economy == null ? 0 : economy.getBalance(player);
    }
    public String format(double amount) {
        return economy == null ? String.format(java.util.Locale.US, "%.2f", amount) : economy.format(amount);
    }
}
