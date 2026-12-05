package me.shadowx.shadowxfp;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;

public final class ShadowXFPExpansion extends PlaceholderExpansion {
    private final ShadowXFP plugin;

    public ShadowXFPExpansion(ShadowXFP plugin) { this.plugin = plugin; }
    @Override public String getIdentifier() { return "shadowxfp"; }
    @Override public String getAuthor() { return "ShadowX"; }
    @Override public String getVersion() { return plugin.getDescription().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        return switch (params.toLowerCase(java.util.Locale.ROOT)) {
            case "online", "total_online" -> String.valueOf(plugin.getRealOnlineCount() + plugin.getVirtualOnlineCount());
            case "real_online" -> String.valueOf(plugin.getRealOnlineCount());
            case "fake_online", "virtual_online" -> String.valueOf(plugin.getVirtualOnlineCount());
            case "fake_total", "virtual_total" -> String.valueOf(plugin.getVirtualProfileCount());
            default -> null;
        };
    }
}
