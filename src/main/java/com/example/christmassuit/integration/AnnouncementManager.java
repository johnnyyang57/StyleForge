package com.example.christmassuit.integration;

import com.example.christmassuit.ChristmasSuitPlugin;
import com.example.christmassuit.model.SuitDefinition;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.logging.Level;

/** Optional in-game broadcast and Discord webhook notifications. */
public final class AnnouncementManager {
    private final ChristmasSuitPlugin plugin;
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build();

    public AnnouncementManager(ChristmasSuitPlugin plugin) {
        this.plugin = plugin;
    }

    public void announceFullSet(String playerName, SuitDefinition suit) {
        String suitName = suit.displayName();
        String gameMessage = format(plugin.getConfig().getString(
            "announcements.full-set.broadcast-message",
            "恭喜 {player} 集齊完整套裝：{suit}！"), playerName, suitName);
        if (plugin.getConfig().getBoolean("announcements.full-set.broadcast", true)) {
            TextColor color = parseColor(plugin.getConfig().getString(
                "announcements.full-set.broadcast-color", "#55FFFF"));
            boolean bold = plugin.getConfig().getBoolean("announcements.full-set.broadcast-bold", true);
            String prefix = plugin.getConfig().getString(
                "announcements.full-set.broadcast-prefix", "✦ 完整套裝達成 ✦ ");
            Component announcement = Component.empty();
            if (prefix != null && !prefix.isBlank()) {
                announcement = announcement.append(styled(plugin.text(prefix), color, bold));
            }
            announcement = announcement.append(styled(plugin.text(gameMessage), color, bold));
            Bukkit.broadcast(announcement);
        }

        if (!plugin.getConfig().getBoolean("announcements.full-set.webhook.enabled", false)) return;
        String url = plugin.getConfig().getString("announcements.full-set.webhook.url", "");
        String message = format(plugin.getConfig().getString(
            "announcements.full-set.webhook.message",
            "🎉 **{player}** 已集齊完整套裝 **{suit}**！"), playerName, suitName);
        sendWebhook(url, message);
    }

    private Component styled(String value, TextColor color, boolean bold) {
        return Component.text(value, color)
            .decoration(TextDecoration.BOLD, bold)
            .decoration(TextDecoration.ITALIC, false);
    }

    /** Accepts a named Minecraft color or a six-digit hex color such as #55FFFF. */
    private TextColor parseColor(String raw) {
        if (raw == null || raw.isBlank()) return NamedTextColor.GOLD;
        String value = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if (value.matches("#[0-9a-f]{6}")) {
            TextColor parsed = TextColor.fromHexString(value);
            return parsed == null ? NamedTextColor.GOLD : parsed;
        }
        return switch (value) {
            case "black" -> NamedTextColor.BLACK;
            case "dark_blue" -> NamedTextColor.DARK_BLUE;
            case "dark_green" -> NamedTextColor.DARK_GREEN;
            case "dark_aqua" -> NamedTextColor.DARK_AQUA;
            case "dark_red" -> NamedTextColor.DARK_RED;
            case "dark_purple" -> NamedTextColor.DARK_PURPLE;
            case "gold" -> NamedTextColor.GOLD;
            case "gray", "grey" -> NamedTextColor.GRAY;
            case "dark_gray", "dark_grey" -> NamedTextColor.DARK_GRAY;
            case "blue" -> NamedTextColor.BLUE;
            case "green" -> NamedTextColor.GREEN;
            case "aqua", "cyan" -> NamedTextColor.AQUA;
            case "red" -> NamedTextColor.RED;
            case "light_purple", "light_pink", "magenta" -> NamedTextColor.LIGHT_PURPLE;
            case "yellow" -> NamedTextColor.YELLOW;
            case "white" -> NamedTextColor.WHITE;
            default -> NamedTextColor.GOLD;
        };
    }

    private String format(String template, String playerName, String suitName) {
        return (template == null ? "{player} collected {suit}" : template)
            .replace("{player}", playerName == null ? "未知玩家" : playerName)
            .replace("{suit}", suitName == null ? "未知套裝" : suitName);
    }

    private void sendWebhook(String url, String message) {
        if (url == null || url.isBlank() || message == null || message.isBlank()) {
            plugin.getLogger().warning("Discord Webhook is enabled but its URL or message is empty.");
            return;
        }
        try {
            URI uri = URI.create(url.trim());
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null
                || !(host.equalsIgnoreCase("discord.com") || host.endsWith(".discord.com")
                    || host.equalsIgnoreCase("discordapp.com") || host.endsWith(".discordapp.com"))
                || uri.getPath() == null || !uri.getPath().startsWith("/api/webhooks/")) {
                plugin.getLogger().warning("Invalid Discord Webhook URL. Expected an HTTPS Discord webhook URL.");
                return;
            }
            String body = "{\"content\":\"" + jsonEscape(message) + "\"}";
            HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
            http.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .whenComplete((response, error) -> {
                    if (error != null) {
                        plugin.getLogger().log(Level.WARNING, "Discord Webhook delivery failed.", error);
                    } else if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        plugin.getLogger().warning("Discord Webhook returned HTTP " + response.statusCode() + ".");
                    }
                });
        } catch (IllegalArgumentException ex) {
            plugin.getLogger().log(Level.WARNING, "Invalid Discord Webhook URL.", ex);
        }
    }

    private String jsonEscape(String value) {
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.toString();
    }
}
