package com.example.christmassuit.command;

import com.example.christmassuit.ChristmasSuitPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Keeps player entry points short; administration remains GUI-first, with
 * explicit reload and confirmed server-restart lifecycle commands available.
 */
public final class ChristmasCommand implements CommandExecutor, TabCompleter {
    private final ChristmasSuitPlugin plugin;
    private final WearableMenu wardrobe;
    private final com.example.christmassuit.shop.ShopManager shop;

    public ChristmasCommand(ChristmasSuitPlugin plugin, WearableMenu wardrobe,
                            com.example.christmassuit.shop.ShopManager shop) {
        this.plugin = plugin;
        this.wardrobe = wardrobe;
        this.shop = shop;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (!canUse(sender)) return true;
            Player player = requirePlayer(sender);
            if (player != null) wardrobe.open(player);
            return true;
        }

        String subcommand = args[0].toLowerCase(Locale.ROOT);
        switch (subcommand) {
            case "help" -> help(sender);
            case "shop" -> {
                if (!canUse(sender)) return true;
                Player player = requirePlayer(sender);
                if (player != null) shop.openShop(player);
            }
            case "admin" -> {
                if (!admin(sender)) return true;
                Player player = requirePlayer(sender);
                if (player != null) shop.openAdminDashboard(player);
            }
            case "reload" -> reloadPlugin(sender);
            case "restart" -> restartServer(sender, args);
            default -> {
                sender.sendMessage(Component.text(plugin.text("未知子指令，輸入 /styleforge help。"), NamedTextColor.RED));
                help(sender);
            }
        }
        return true;
    }

    private boolean canUse(CommandSender sender) {
        if (plugin.hasUsePermission(sender)) return true;
        sender.sendMessage(Component.text(plugin.text("你沒有使用 StyleForge（造型工坊）的權限。"), NamedTextColor.RED));
        return false;
    }

    private boolean admin(CommandSender sender) {
        if (plugin.hasAdminPermission(sender)) return true;
        sender.sendMessage(Component.text(plugin.text("你沒有管理員權限。"), NamedTextColor.RED));
        return false;
    }

    private Player requirePlayer(CommandSender sender) {
        if (sender instanceof Player player) return player;
        sender.sendMessage(Component.text(plugin.text("此指令僅限玩家使用。"), NamedTextColor.RED));
        return null;
    }

    private void help(CommandSender sender) {
        sender.sendMessage(Component.text(plugin.text("=== StyleForge（造型工坊）指令 ==="), NamedTextColor.GOLD));
        sender.sendMessage(Component.text(plugin.text("/styleforge - 開啟配件收藏與穿戴面板（舊指令：/xmas）"), NamedTextColor.YELLOW));
        sender.sendMessage(Component.text(plugin.text("/styleforge shop - 開啟套裝商城"), NamedTextColor.YELLOW));
        if (plugin.hasAdminPermission(sender)) {
            sender.sendMessage(Component.text(plugin.text("/styleforge admin - 開啟完整管理中心"), NamedTextColor.AQUA));
        }
        sender.sendMessage(Component.text(plugin.text("/styleforge help - 顯示指令說明"), NamedTextColor.GRAY));
        if (plugin.hasAdminPermission(sender)) {
            sender.sendMessage(Component.text(plugin.text("/styleforge reload - 重新載入插件設定"), NamedTextColor.AQUA));
            sender.sendMessage(Component.text(plugin.text("/styleforge restart - 重新啟動伺服器（需二次確認）"), NamedTextColor.RED));
        }
    }

    private void reloadPlugin(CommandSender sender) {
        if (!admin(sender)) return;
        try {
            plugin.reloadAll();
            sender.sendMessage(Component.text(plugin.text("StyleForge 設定已重新載入。"), NamedTextColor.GREEN));
        } catch (RuntimeException ex) {
            plugin.getLogger().severe("Failed to reload plugin configuration: " + ex.getMessage());
            ex.printStackTrace();
            sender.sendMessage(Component.text(plugin.text("設定重新載入失敗，請檢查伺服器控制台。"), NamedTextColor.RED));
        }
    }

    private void restartServer(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        if (args.length == 1) {
            sender.sendMessage(Component.text(plugin.text("伺服器即將重新啟動。請輸入 /styleforge restart confirm 確認。"), NamedTextColor.YELLOW));
            return;
        }
        if (args.length != 2 || !args[1].equalsIgnoreCase("confirm")) {
            sender.sendMessage(Component.text(plugin.text("用法：/styleforge restart confirm"), NamedTextColor.RED));
            return;
        }

        File spigotFile = new File("spigot.yml");
        if (!spigotFile.isFile()) {
            sender.sendMessage(Component.text(plugin.text("找不到 spigot.yml，無法安全執行伺服器重啟。"), NamedTextColor.RED));
            return;
        }

        String configuredScript = YamlConfiguration.loadConfiguration(spigotFile)
            .getString("settings.restart-script", "").trim();
        File script = resolveRestartScript(configuredScript);
        if (script == null || !script.isFile()) {
            sender.sendMessage(Component.text(plugin.text("spigot.yml 的 settings.restart-script 未設定或檔案不存在；已取消重啟。"), NamedTextColor.RED));
            return;
        }

        sender.sendMessage(Component.text(plugin.text("已確認重啟，正在呼叫 Spigot restart-script……"), NamedTextColor.RED));
        boolean dispatched = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "restart");
        if (!dispatched) {
            sender.sendMessage(Component.text(plugin.text("無法呼叫伺服器內建 restart 指令，請使用控制台檢查。"), NamedTextColor.RED));
        }
    }

    private File resolveRestartScript(String configuredScript) {
        if (configuredScript == null || configuredScript.isBlank()) return null;
        // Match Spigot's own restart-script parsing (first whitespace-delimited token).
        // This prevents a quoted path with spaces from passing our check while Spigot
        // itself would fail to locate it and stop without restarting.
        String[] tokens = configuredScript.split(" ");
        if (tokens.length == 0 || tokens[0].isBlank() || tokens[0].startsWith("\"")) return null;
        // Spigot resolves this path relative to the server process working directory.
        return new File(tokens[0]);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>(List.of("shop", "help"));
            if (plugin.hasAdminPermission(sender)) options.addAll(List.of("admin", "reload", "restart"));
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return options.stream().filter(option -> option.startsWith(prefix)).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("restart") && plugin.hasAdminPermission(sender)) {
            return "confirm".startsWith(args[1].toLowerCase(Locale.ROOT)) ? List.of("confirm") : List.of();
        }
        return List.of();
    }
}
