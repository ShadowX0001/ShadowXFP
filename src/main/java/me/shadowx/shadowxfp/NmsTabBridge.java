package me.shadowx.shadowxfp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.*;
import java.util.*;

/**
 * Sends player-info entries through the viewer's actual Paper connection.
 * TAB's own Bukkit player collection is intentionally not modified: these are
 * client-side presentation entries, not server-side Player instances.
 */
public final class NmsTabBridge {
    private final ShadowXFP plugin;
    private final ClassLoader loader;
    private final Class<?> packetClass, entryClass, actionClass, gameProfileClass, gameTypeClass, componentClass;
    private final Constructor<?> packetConstructor, entryConstructor, removeConstructor;
    private final Method getHandle, send;
    private final String[] entryNames;

    @SuppressWarnings({"unchecked","rawtypes"})
    public NmsTabBridge(ShadowXFP plugin) throws Exception {
        this.plugin=plugin;
        this.loader=plugin.getClass().getClassLoader();
        packetClass=Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket",false,loader);
        entryClass=Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket$Entry",false,loader);
        actionClass=Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket$Action",false,loader);
        gameProfileClass=Class.forName("com.mojang.authlib.GameProfile",false,loader);
        gameTypeClass=Class.forName("net.minecraft.world.level.GameType",false,loader);
        componentClass=Class.forName("net.minecraft.network.chat.Component",false,loader);
        Class<?> removeClass=Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket",false,loader);
        Constructor<?> pc=null;
        for(Constructor<?> c:packetClass.getDeclaredConstructors()){
            Class<?>[] p=c.getParameterTypes();
            if(p.length==2 && p[0].isAssignableFrom(EnumSet.class) && java.util.Collection.class.isAssignableFrom(p[1])){pc=c;break;}
        }
        if(pc==null)throw new NoSuchMethodException("PlayerInfoUpdatePacket(EnumSet, Collection)");
        pc.setAccessible(true);packetConstructor=pc;
        entryConstructor=Arrays.stream(entryClass.getDeclaredConstructors())
                .max(Comparator.comparingInt(Constructor::getParameterCount)).orElseThrow();
        entryConstructor.setAccessible(true);
        Constructor<?> rc=null;
        for(Constructor<?> c:removeClass.getDeclaredConstructors()){
            if(c.getParameterCount()==1 && java.util.Collection.class.isAssignableFrom(c.getParameterTypes()[0])){rc=c;break;}
        }
        if(rc==null)throw new NoSuchMethodException("PlayerInfoRemovePacket(Collection)");
        rc.setAccessible(true);removeConstructor=rc;
        if(entryClass.isRecord()){
            RecordComponent[] parts=entryClass.getRecordComponents();
            entryNames=new String[parts.length];
            for(int i=0;i<parts.length;i++)entryNames[i]=parts[i].getName();
        } else entryNames=null;
        Class<?> craft=Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer",false,loader);
        getHandle=craft.getMethod("getHandle");
        Class<?> connection=Class.forName("net.minecraft.server.network.ServerGamePacketListenerImpl",false,loader);
        send=Arrays.stream(connection.getMethods()).filter(m->m.getName().equals("send")&&m.getParameterCount()==1).findFirst().orElseThrow();
        plugin.getLogger().info("Native Paper player-info bridge initialized.");
    }

    public void add(Player viewer,String name,UUID uuid){
        if(viewer==null||!viewer.isOnline())return;
        try{
            Object profile=createProfile(name,uuid);
            Object display=toNmsComponent(plugin.getTabDisplayName(name));
            Object gameMode=Enum.valueOf((Class)gameTypeClass,"SURVIVAL");
            int min=Math.max(0,plugin.getConfig().getInt("settings.tab.ping-min",25));
            int max=Math.max(min,plugin.getConfig().getInt("settings.tab.ping-max",190));
            int ping=java.util.concurrent.ThreadLocalRandom.current().nextInt(min,max+1);
            Object[] args=new Object[entryConstructor.getParameterCount()];
            for(int i=0;i<args.length;i++){
                String field=entryNames==null?null:entryNames[i];
                Class<?> type=entryConstructor.getParameterTypes()[i];
                if(type==UUID.class)args[i]=uuid;
                else if(type==gameProfileClass)args[i]=profile;
                else if(type==gameTypeClass)args[i]=gameMode;
                else if(type==componentClass)args[i]=display;
                else if("listed".equals(field))args[i]=true;
                else if("showHat".equals(field))args[i]=true;
                else if("listOrder".equals(field))args[i]=0;
                else if("latency".equals(field))args[i]=ping;
                else if(type==boolean.class)args[i]=false;
                else if(type==int.class)args[i]=0;
                else args[i]=null;
            }
            Object entry=entryConstructor.newInstance(args);
            EnumSet actions=EnumSet.noneOf((Class)actionClass);
            for(String action:List.of("ADD_PLAYER","UPDATE_LISTED","UPDATE_LATENCY","UPDATE_GAME_MODE","UPDATE_DISPLAY_NAME"))
                actions.add(Enum.valueOf((Class)actionClass,action));
            Object packet=packetConstructor.newInstance(actions,List.of(entry));
            sendDirect(viewer,packet);
        }catch(Throwable ex){
            Throwable cause=ex instanceof InvocationTargetException i&&i.getCause()!=null?i.getCause():ex;
            plugin.getLogger().warning("Native TAB add failed for "+name+": "+cause.getClass().getSimpleName()+": "+cause.getMessage());
        }
    }

    public void remove(Player viewer,UUID uuid){
        if(viewer==null||!viewer.isOnline())return;
        try{
            Object packet=removeConstructor.newInstance(List.of(uuid));
            sendDirect(viewer,packet);
        }catch(Throwable ex){plugin.getLogger().warning("Native TAB remove failed: "+ex.getMessage());}
    }

    private Object toNmsComponent(String legacyText)throws Exception{
        net.kyori.adventure.text.Component adventure=LegacyComponentSerializer.legacyAmpersand().deserialize(legacyText);
        Class<?> paper=Class.forName("io.papermc.paper.adventure.PaperAdventure",false,loader);
        for(Method method:paper.getDeclaredMethods()){
            if(!Modifier.isStatic(method.getModifiers())||!method.getName().equals("asVanilla")
                    ||method.getParameterCount()!=1||!method.getParameterTypes()[0].isInstance(adventure))continue;
            try{method.setAccessible(true);}catch(Throwable ignored){}
            Object result=method.invoke(null,adventure);
            if(result!=null&&componentClass.isInstance(result))return result;
        }
        return componentClass.getMethod("literal",String.class).invoke(null,legacyText.replaceAll("(?i)&[0-9a-fk-orx]",""));
    }

    private Object createProfile(String name,UUID uuid)throws Exception{
        Object profile=gameProfileClass.getConstructor(UUID.class,String.class).newInstance(uuid,name);
        String value=plugin.getConfig().getString("skins."+name+".value","");
        String signature=plugin.getConfig().getString("skins."+name+".signature","");
        if(plugin.getConfig().getBoolean("skins.enabled",true)&&value!=null&&!value.isBlank()){
            Class<?> propertyClass=Class.forName("com.mojang.authlib.properties.Property",false,loader);
            Object property=signature==null||signature.isBlank()
                    ?propertyClass.getConstructor(String.class,String.class).newInstance("textures",value)
                    :propertyClass.getConstructor(String.class,String.class,String.class).newInstance("textures",value,signature);
            Object properties=gameProfileClass.getMethod("getProperties").invoke(profile);
            Method put=Arrays.stream(properties.getClass().getMethods()).filter(m->m.getName().equals("put")&&m.getParameterCount()==2).findFirst().orElseThrow();
            put.invoke(properties,"textures",property);
        }
        return profile;
    }

    private void sendDirect(Player viewer,Object packet)throws Exception{
        Object handle=getHandle.invoke(viewer);
        Field field=null;
        for(Class<?> c=handle.getClass();c!=null&&field==null;c=c.getSuperclass()){
            try{field=c.getDeclaredField("connection");}catch(NoSuchFieldException ignored){}
        }
        if(field==null)throw new NoSuchFieldException("ServerPlayer.connection");
        field.setAccessible(true);
        send.invoke(field.get(handle),packet);
    }
}
