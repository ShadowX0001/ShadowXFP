package me.shadowx.shadowxfp;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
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
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public final class PacketEventsBridge {
    private final ShadowXFP plugin;
    private final java.util.Set<String> trackedWaypoints = ConcurrentHashMap.newKeySet();
    private final java.util.Set<String> intentionalRemovals = ConcurrentHashMap.newKeySet();

    public PacketEventsBridge(ShadowXFP plugin) {
        this.plugin = plugin;
        PacketEvents.getAPI().getEventManager().registerListener(new PacketListenerAbstract(PacketListenerPriority.MONITOR) {
            @Override
            public void onPacketSend(PacketSendEvent event) {
                try {
                    if (event.getPacketType() == com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server.PLAYER_INFO_REMOVE) {
                        WrapperPlayServerPlayerInfoRemove remove = new WrapperPlayServerPlayerInfoRemove(event);
                        List<UUID> kept = remove.getProfileIds().stream().filter(id ->
                                !plugin.isVirtualUuid(id) || intentionalRemovals.contains(event.getUser().getUUID() + ":" + id)).toList();
                        if (kept.size() != remove.getProfileIds().size()) {
                            if (kept.isEmpty()) event.setCancelled(true);
                            else {
                                remove.setProfileIds(kept);
                                event.markForReEncode(true);
                            }
                        }
                    } else if (event.getPacketType() == com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server.PLAYER_INFO_UPDATE) {
                        WrapperPlayServerPlayerInfoUpdate update = new WrapperPlayServerPlayerInfoUpdate(event);
                        boolean changed = false;
                        for (WrapperPlayServerPlayerInfoUpdate.PlayerInfo entry : update.getEntries()) {
                            if (plugin.isVirtualUuid(entry.getProfileId()) && !entry.isListed()) {
                                entry.setListed(true);
                                changed = true;
                            }
                        }
                        if (changed) {
                            update.setEntries(update.getEntries());
                            event.markForReEncode(true);
                        }
                    }
                } catch (Throwable ex) {
                    plugin.getLogger().fine("TAB packet guard skipped a packet: " + ex.getMessage());
                }
            }
        });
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
            int min = Math.max(0, config.getInt("settings.tab.ping-min", 25));
            int max = Math.max(min, config.getInt("settings.tab.ping-max", 190));
            int ping = ThreadLocalRandom.current().nextInt(min, max + 1);
            String displayName = plugin.getTabDisplayName(name);
            WrapperPlayServerPlayerInfoUpdate.PlayerInfo info =
                    new WrapperPlayServerPlayerInfoUpdate.PlayerInfo(profile, true, ping, GameMode.SURVIVAL,
                            LegacyComponentSerializer.legacySection().deserialize(displayName), null, 0, true);
            WrapperPlayServerPlayerInfoUpdate packet = new WrapperPlayServerPlayerInfoUpdate(
                    EnumSet.of(WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER,
                            WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LISTED,
                            WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LATENCY,
                            WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_DISPLAY_NAME), info);
            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, packet);
        } catch (Throwable ex) {
            plugin.getLogger().warning("TAB profile send failed for " + name + ": " + ex.getMessage());
        }
    }

    public void sendWaypoint(Player viewer, String name, UUID uuid, boolean track) {
        if (!viewer.isOnline()) return;
        FileConfiguration config = plugin.getConfig();
        String path = "locator." + name;
        String key = viewer.getUniqueId() + ":" + name.toLowerCase(Locale.ROOT);
        if (!track) {
            if (trackedWaypoints.remove(key)) {
                try {
                    TrackedWaypoint waypoint = createWaypoint(config, path, name);
                    PacketEvents.getAPI().getPlayerManager().sendPacket(viewer,
                            new WrapperPlayServerWaypoint(WrapperPlayServerWaypoint.Operation.UNTRACK, waypoint));
                } catch (Throwable ignored) { }
            }
            return;
        }
        if (!config.getBoolean("settings.locator.enabled", true)
                || !config.contains(path + ".x") || !config.contains(path + ".y") || !config.contains(path + ".z")) return;
        String world = config.getString(path + ".world", "");
        if (!world.isBlank() && !viewer.getWorld().getName().equals(world)) {
            if (trackedWaypoints.remove(key)) {
                try {
                    PacketEvents.getAPI().getPlayerManager().sendPacket(viewer,
                            new WrapperPlayServerWaypoint(WrapperPlayServerWaypoint.Operation.UNTRACK,
                                    createWaypoint(config, path, name)));
                } catch (Throwable ignored) { }
            }
            return;
        }
        try {
            TrackedWaypoint waypoint = createWaypoint(config, path, name);
            WrapperPlayServerWaypoint.Operation operation = trackedWaypoints.add(key)
                    ? WrapperPlayServerWaypoint.Operation.TRACK : WrapperPlayServerWaypoint.Operation.UPDATE;
            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer,
                    new WrapperPlayServerWaypoint(operation, waypoint));
        } catch (Throwable ex) {
            plugin.getLogger().warning("Locator marker update failed for " + name + ": " + ex.getMessage());
        }
    }

    private TrackedWaypoint createWaypoint(FileConfiguration config, String path, String name) {
        int x = config.getInt(path + ".x"), y = config.getInt(path + ".y"), z = config.getInt(path + ".z");
        return new TrackedWaypoint(Either.createRight("shadowxfp:" + name.toLowerCase(Locale.ROOT)),
                new WaypointIcon(WaypointIcon.ICON_STYLE_DEFAULT, new Color(0, 170, 255)),
                new Vec3iWaypointInfo(new Vector3i(x, y, z)));
    }

    public void sendTabRemove(Player viewer, UUID uuid) {
        if (!viewer.isOnline()) return;
        String key = viewer.getUniqueId() + ":" + uuid;
        intentionalRemovals.add(key);
        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, new WrapperPlayServerPlayerInfoRemove(uuid));
        } catch (Throwable ex) {
            plugin.getLogger().fine("TAB profile remove failed: " + ex.getMessage());
        } finally {
            intentionalRemovals.remove(key);
        }
    }
}
