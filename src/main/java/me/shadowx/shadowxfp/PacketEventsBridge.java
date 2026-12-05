package me.shadowx.shadowxfp;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.color.Color;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.protocol.world.waypoint.TrackedWaypoint;
import com.github.retrooper.packetevents.protocol.world.waypoint.Vec3iWaypointInfo;
import com.github.retrooper.packetevents.protocol.world.waypoint.WaypointIcon;
import com.github.retrooper.packetevents.util.Either;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWaypoint;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.ChatColor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

public final class PacketEventsBridge {
    private final ShadowXFP plugin;
    private final java.util.Set<String> trackedWaypoints = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public PacketEventsBridge(ShadowXFP plugin) {
        this.plugin = plugin;
    }

    public void sendTabAdd(Player viewer, String name, UUID uuid) {
        if (!viewer.isOnline()) return;
        try {
            UserProfile profile = new UserProfile(uuid, name);
            FileConfiguration config = plugin.getConfig();
            String skinValue = config.getString("skins." + name + ".value", "");
            String skinSignature = config.getString("skins." + name + ".signature", "");
            if (config.getBoolean("skins.enabled", true) && skinValue != null && !skinValue.isBlank()) {
                try {
                    Class<?> propertyClass = Class.forName("com.github.retrooper.packetevents.protocol.player.TextureProperty");
                    Object property = propertyClass.getConstructor(String.class, String.class, String.class)
                            .newInstance("textures", skinValue, skinSignature);
                    @SuppressWarnings("unchecked")
                    List<Object> properties = (List<Object>) (List<?>) profile.getTextureProperties();
                    properties.add(property);
                } catch (ReflectiveOperationException ex) {
                    plugin.getLogger().warning("Could not apply configured skin for " + name + ": " + ex.getMessage());
                }
            }
            String displayName = plugin.getTabDisplayName(name);
            WrapperPlayServerPlayerInfoUpdate.PlayerInfo info =
                    new WrapperPlayServerPlayerInfoUpdate.PlayerInfo(profile, true,
                            java.util.concurrent.ThreadLocalRandom.current().nextInt(
                                    Math.max(0, config.getInt("settings.tab.ping-min", 25)),
                                    Math.max(Math.max(0, config.getInt("settings.tab.ping-min", 25)) + 1,
                                            config.getInt("settings.tab.ping-max", 190) + 1)), GameMode.SURVIVAL,
                            LegacyComponentSerializer.legacySection().deserialize(displayName), null);
            WrapperPlayServerPlayerInfoUpdate packet = new WrapperPlayServerPlayerInfoUpdate(
                    EnumSet.of(
                            WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER,
                            WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LISTED,
                            WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LATENCY,
                            WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_DISPLAY_NAME
                    ), info);
            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, packet);
        } catch (Throwable ex) {
            plugin.getLogger().warning("TAB profile send failed for " + name + ": " + ex.getMessage());
        }
    }

    public void sendWaypoint(Player viewer, String name, UUID uuid, boolean track) {
        if (!viewer.isOnline()) return;
        FileConfiguration config = plugin.getConfig();
        if (track && !config.getBoolean("settings.locator.enabled", false)) return;
        String path = "locator." + name;
        if (!config.contains(path + ".x") || !config.contains(path + ".y") || !config.contains(path + ".z")) return;
        try {
            TrackedWaypoint waypoint = new TrackedWaypoint(Either.createRight("shadowxfp:" + name.toLowerCase(java.util.Locale.ROOT)),
                    new WaypointIcon(WaypointIcon.ICON_STYLE_DEFAULT, new Color(0, 170, 255)),
                    new Vec3iWaypointInfo(new Vector3i(config.getInt(path + ".x"),
                            config.getInt(path + ".y"), config.getInt(path + ".z"))));
            WrapperPlayServerWaypoint.Operation operation = track
                    ? (trackedWaypoints.add(viewer.getUniqueId() + ":" + name.toLowerCase(java.util.Locale.ROOT))
                        ? WrapperPlayServerWaypoint.Operation.TRACK : WrapperPlayServerWaypoint.Operation.UPDATE)
                    : WrapperPlayServerWaypoint.Operation.UNTRACK;
            if (!track) trackedWaypoints.remove(viewer.getUniqueId() + ":" + name.toLowerCase(java.util.Locale.ROOT));
            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer,
                    new WrapperPlayServerWaypoint(operation, waypoint));
        } catch (Throwable ex) {
            plugin.getLogger().warning("Locator marker update failed for " + name + ": " + ex.getMessage());
        }
    }

    public void sendTabRemove(Player viewer, UUID uuid) {
        if (!viewer.isOnline()) return;
        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer,
                    new WrapperPlayServerPlayerInfoRemove(uuid));
        } catch (Throwable ex) {
            plugin.getLogger().fine("TAB profile remove failed: " + ex.getMessage());
        }
    }
}
