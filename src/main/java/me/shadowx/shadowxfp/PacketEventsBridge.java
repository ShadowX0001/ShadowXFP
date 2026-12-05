package me.shadowx.shadowxfp;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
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
            @Override public void onPacketSend(PacketSendEvent event) {
                try {
                    if (event.getPacketType() == com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server.PLAYER_INFO_REMOVE) {
                        WrapperPlayServerPlayerInfoRemove packet = new WrapperPlayServerPlayerInfoRemove(event);
                        List<UUID> original = packet.getProfileIds();
                        List<UUID> kept = original.stream().filter(id -> !plugin.isVirtualUuid(id)
                                || intentionalRemovals.contains(event.getUser().getUUID()+":"+id)).toList();
                        if (kept.size()!=original.size()) {
                            if (kept.isEmpty()) event.setCancelled(true);
                            else { packet.setProfileIds(kept); packet.write(); }
                        }
                    } else if (event.getPacketType() == com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server.PLAYER_INFO_UPDATE) {
                        WrapperPlayServerPlayerInfoUpdate packet = new WrapperPlayServerPlayerInfoUpdate(event);
                        boolean changed=false;
                        for (WrapperPlayServerPlayerInfoUpdate.PlayerInfo entry:packet.getEntries()) {
                            if (plugin.isVirtualUuid(entry.getProfileId()) && !entry.isListed()) { entry.setListed(true); changed=true; }
                        }
                        if(changed){ packet.setEntries(packet.getEntries()); packet.write(); }
                    }
                } catch(Throwable ex){ plugin.getLogger().warning("TAB packet guard failed for "+event.getPacketType()+": "+ex.getClass().getSimpleName()+": "+ex.getMessage()); }
            }
        });
    }
    public void sendTabAdd(Player viewer,String name,UUID uuid){
        if(!viewer.isOnline())return;
        try{
            UserProfile profile=new UserProfile(uuid,name);
            FileConfiguration c=plugin.getConfig();
            String value=c.getString("skins."+name+".value","");
            String signature=c.getString("skins."+name+".signature","");
            if(c.getBoolean("skins.enabled",true)&&value!=null&&!value.isBlank()){
                try{
                    Class<?> type=Class.forName("com.github.retrooper.packetevents.protocol.player.TextureProperty");
                    Object property=type.getConstructor(String.class,String.class,String.class).newInstance("textures",value,signature);
                    @SuppressWarnings("unchecked") List<Object> props=(List<Object>)(List<?>)profile.getTextureProperties();
                    props.add(property);
                }catch(ReflectiveOperationException ex){plugin.getLogger().warning("Skin property failed for "+name+": "+ex.getMessage());}
            }
            int min=Math.max(0,c.getInt("settings.tab.ping-min",25)),max=Math.max(min,c.getInt("settings.tab.ping-max",190));
            int ping=ThreadLocalRandom.current().nextInt(min,max+1);
            var info=new WrapperPlayServerPlayerInfoUpdate.PlayerInfo(profile,true,ping,GameMode.SURVIVAL,
                    LegacyComponentSerializer.legacySection().deserialize(plugin.getTabDisplayName(name)),null,0,true);
            var packet=new WrapperPlayServerPlayerInfoUpdate(EnumSet.of(
                    WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER,WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LISTED,
                    WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LATENCY,WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_DISPLAY_NAME),info);
            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer,packet);
        }catch(Throwable ex){plugin.getLogger().warning("TAB profile send failed for "+name+": "+ex.getMessage());}
    }
    private TrackedWaypoint waypoint(FileConfiguration c,String path,String name){
        return new TrackedWaypoint(Either.createRight("shadowxfp:"+name.toLowerCase(Locale.ROOT)),
                new WaypointIcon(WaypointIcon.ICON_STYLE_DEFAULT,new Color(0,170,255)),
                new Vec3iWaypointInfo(new Vector3i(c.getInt(path+".x"),c.getInt(path+".y"),c.getInt(path+".z"))));
    }
    public void sendWaypoint(Player viewer,String name,UUID uuid,boolean track){
        if(!viewer.isOnline())return;
        FileConfiguration c=plugin.getConfig(); String path="locator."+name;
        String key=viewer.getUniqueId()+":"+name.toLowerCase(Locale.ROOT);
        if(!track){
            if(trackedWaypoints.remove(key)&&c.contains(path+".x"))try{
                PacketEvents.getAPI().getPlayerManager().sendPacket(viewer,new WrapperPlayServerWaypoint(
                        WrapperPlayServerWaypoint.Operation.UNTRACK,waypoint(c,path,name)));
            }catch(Throwable ignored){}
            return;
        }
        if(!c.getBoolean("settings.locator.enabled",true)||!c.contains(path+".x")||!c.contains(path+".y")||!c.contains(path+".z"))return;
        String world=c.getString(path+".world","");
        if(c.getBoolean("settings.locator.require-same-world",true)&&!world.isBlank()&&!viewer.getWorld().getName().equals(world)){
            if(trackedWaypoints.remove(key))try{PacketEvents.getAPI().getPlayerManager().sendPacket(viewer,
                    new WrapperPlayServerWaypoint(WrapperPlayServerWaypoint.Operation.UNTRACK,waypoint(c,path,name)));}catch(Throwable ignored){}
            return;
        }
        try{
            TrackedWaypoint w=waypoint(c,path,name);
            var op=trackedWaypoints.add(key)?WrapperPlayServerWaypoint.Operation.TRACK:WrapperPlayServerWaypoint.Operation.UPDATE;
            PacketEvents.getAPI().getPlayerManager().sendPacket(viewer,new WrapperPlayServerWaypoint(op,w));
        }catch(Throwable ex){plugin.getLogger().warning("Locator update failed for "+name+": "+ex.getMessage());}
    }
    public void sendTabRemove(Player viewer,UUID uuid){
        if(!viewer.isOnline())return;
        String key=viewer.getUniqueId()+":"+uuid; intentionalRemovals.add(key);
        try{PacketEvents.getAPI().getPlayerManager().sendPacket(viewer,new WrapperPlayServerPlayerInfoRemove(uuid));}
        catch(Throwable ex){plugin.getLogger().fine("TAB remove failed: "+ex.getMessage());}
        finally{intentionalRemovals.remove(key);}
    }
}