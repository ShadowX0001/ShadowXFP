package me.shadowx.shadowxfp;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.TabCompleteEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

public final class ShadowXFP extends JavaPlugin implements Listener {
    private final Map<String, FakeData> fakePlayers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<UUID, Map<Integer, String>> openGuis = new HashMap<>();
    private final Set<String> onlineFakePlayers = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Random random = new Random();
    private final Map<String, Integer> fakePings = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, String> lastActivityMessages = new java.util.concurrent.ConcurrentHashMap<>();
    private File statsFile;
    private YamlConfiguration stats;
    private BukkitTask activityTask;
    private BukkitTask economyTask;
    private BukkitTask tabSyncTask;
    private boolean packetEventsReady;
    private Object packetBridge;
    private Object nmsTabBridge;
    private String nativeTabStatus = "not initialized";

    private record FakeData(String name, UUID uuid) {}

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadStats();
        loadPlayers();
        packetEventsReady = initializePacketBridge();
        initializeNmsTabBridge();
        Bukkit.getPluginManager().registerEvents(this, this);
        registerPlaceholderExpansion();
        registerTabPlaceholders();
        refreshAllViewers();
        startTasks();
        getLogger().info("ShadowXFP enabled: " + fakePlayers.size() + " virtual profiles.");
        if (!packetEventsReady) {
            getLogger().warning("PacketEvents is unavailable: locator markers are disabled. Native Paper TAB bridge status is logged separately.");
        }
    }

    @Override
    public void onDisable() {
        cancelTasks();
        if (tabSyncTask != null) tabSyncTask.cancel();
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            for (FakeData fake : fakePlayers.values()) { sendWaypoint(viewer, fake, false); sendTabRemove(viewer, fake); }
            viewer.setPlayerListHeaderFooter("", "");
        }
        saveStats();
    }

    private void loadStats() {
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        statsFile = new File(getDataFolder(), "stats.yml");
        stats = YamlConfiguration.loadConfiguration(statsFile);
    }

    private void saveStats() {
        if (stats == null || statsFile == null) return;
        try { stats.save(statsFile); }
        catch (IOException ex) { getLogger().severe("Could not save stats.yml: " + ex.getMessage()); }
    }

    private void loadPlayers() {
        fakePlayers.clear();
        if (getConfig().getBoolean("settings.persist-players", true)) for (String name : getConfig().getStringList("players")) {
            if (validName(name)) fakePlayers.put(name, new FakeData(name, uuidFor(name)));
        }
        onlineFakePlayers.clear();
        if (getConfig().getBoolean("settings.persist-online-state", true)) {
            for (String name : getConfig().getStringList("online-players")) {
                if (fakePlayers.containsKey(name)) onlineFakePlayers.add(name);
            }
        }
        for (FakeData fake : fakePlayers.values()) {
            String key = "players." + fake.name().toLowerCase(Locale.ROOT);
            if (!stats.contains(key + ".balance")) stats.set(key + ".balance", getConfig().getDouble("settings.economy.starting-balance", 100.0));
            if (!stats.contains(key + ".advancements")) stats.set(key + ".advancements", 0);
            if (!stats.contains(key + ".kills")) stats.set(key + ".kills", 0);
            if (!stats.contains(key + ".playtime")) stats.set(key + ".playtime", 0L);
        }
        saveStats();
    }

    private void savePlayers() {
        if (getConfig().getBoolean("settings.persist-players", true)) getConfig().set("players", new ArrayList<>(fakePlayers.keySet()));
        else getConfig().set("players", null);
        getConfig().set("online-players", new ArrayList<>(onlineFakePlayers));
        saveConfig();
        saveStats();
    }

    private boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9_]{3,16}");
    }

    private UUID uuidFor(String name) {
        return UUID.nameUUIDFromBytes(("ShadowXFP:" + name.toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8));
    }

    private String key(FakeData fake) { return "players." + fake.name().toLowerCase(Locale.ROOT); }
    private String color(String text) { return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text); }
    private String prefix() { return color(getConfig().getString("settings.prefix", "&8[&bShadowXFP&8] &r")); }
    private void msg(CommandSender sender, String path, String fallback) {
        sender.sendMessage(prefix() + color(getConfig().getString(path, fallback)));
    }
    private void raw(CommandSender sender, String text) { sender.sendMessage(prefix() + color(text)); }
    private void broadcast(String text) { Bukkit.broadcastMessage(color(text)); }

    private boolean isFakeOnline(FakeData fake) { return onlineFakePlayers.contains(fake.name()); }

    public boolean isVirtualUuid(UUID uuid) {
        if (uuid == null) return false;
        for (FakeData fake : fakePlayers.values()) if (fake.uuid().equals(uuid)) return true;
        return false;
    }

    public int getVirtualOnlineCount() { return onlineFakePlayers.size(); }
    public int getVirtualProfileCount() { return fakePlayers.size(); }
    public int getRealOnlineCount() { return Bukkit.getOnlinePlayers().size(); }

    /**
     * Return the fake profile's tab-list sort key using the same GROUPS order
     * configured in plugins/TAB/config.yml. Lower listOrder values are placed first.
     */
    public int getFakeTabListOrder(String playerName) {
        String group = getConfig().getString("settings.default-group", "member");
        if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            try {
                FakeData fake = find(playerName);
                if (fake != null) {
                    Class<?> provider = Class.forName("net.luckperms.api.LuckPermsProvider");
                    Object api = provider.getMethod("get").invoke(null);
                    Object manager = api.getClass().getMethod("getUserManager").invoke(api);
                    Object user = manager.getClass().getMethod("getUser", UUID.class).invoke(manager, fake.uuid());
                    if (user != null) group = String.valueOf(user.getClass().getMethod("getPrimaryGroup").invoke(user));
                }
            } catch (Throwable ex) {
                getLogger().fine("Could not resolve fake player's LuckPerms group for TAB ordering: " + ex.getMessage());
            }
        }
        org.bukkit.plugin.Plugin tab = Bukkit.getPluginManager().getPlugin("TAB");
        if (tab == null) return 30000;
        try {
            File tabConfigFile = new File(tab.getDataFolder(), "config.yml");
            YamlConfiguration tabConfig = YamlConfiguration.loadConfiguration(tabConfigFile);
            for (String rule : tabConfig.getStringList("scoreboard-teams.sorting-types")) {
                if (rule == null || !rule.regionMatches(true, 0, "GROUPS:", 0, 7)) continue;
                String[] groups = rule.substring(7).split(",");
                for (int i = 0; i < groups.length; i++) {
                    if (groups[i].trim().equalsIgnoreCase(group)) return Math.min(30000, i * 10 + 1);
                }
                // An unlisted group belongs after every explicitly ordered rank.
                return Math.min(30000, groups.length * 10 + 1);
            }
        } catch (Throwable ex) {
            getLogger().fine("Could not read TAB sorting order: " + ex.getMessage());
        }
        return 30000;
    }

    public int getFakePing(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        int min = Math.max(0, getConfig().getInt("settings.tab.ping-min", 25));
        int max = Math.max(min, getConfig().getInt("settings.tab.ping-max", 190));
        return fakePings.computeIfAbsent(key, ignored -> ThreadLocalRandom.current().nextInt(min, max + 1));
    }

    private void registerPlaceholderExpansion() {
        if (!Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) return;
        try {
            Class<?> type = Class.forName("me.shadowx.shadowxfp.ShadowXFPExpansion", true, getClass().getClassLoader());
            Object expansion = type.getConstructor(ShadowXFP.class).newInstance(this);
            Object registered = type.getMethod("register").invoke(expansion);
            getLogger().info("PlaceholderAPI expansion registration: " + registered);
        } catch (Throwable ex) {
            getLogger().warning("PlaceholderAPI expansion could not be registered: " + ex.getMessage());
        }
    }

    private void registerTabPlaceholders() {
        if (!Bukkit.getPluginManager().isPluginEnabled("TAB")) return;
        try {
            Class<?> tabApiClass = Class.forName("me.neznamy.tab.api.TabAPI", true, getClass().getClassLoader());
            Object tabApi = tabApiClass.getMethod("getInstance").invoke(null);
            Object manager = tabApi.getClass().getMethod("getPlaceholderManager").invoke(tabApi);
            Method register = manager.getClass().getMethod("registerServerPlaceholder",
                    String.class, int.class, java.util.function.Supplier.class);
            register.trySetAccessible();
            java.util.function.Supplier<String> total = () ->
                    String.valueOf(getRealOnlineCount() + getVirtualOnlineCount());
            java.util.function.Supplier<String> real = () -> String.valueOf(getRealOnlineCount());
            java.util.function.Supplier<String> fake = () -> String.valueOf(getVirtualOnlineCount());
            register.invoke(manager, "%online%", 1000, total);
            register.invoke(manager, "%serveronline%", 1000, total);
            register.invoke(manager, "%shadowxfp_online%", 1000, total);
            register.invoke(manager, "%shadowxfp_real_online%", 1000, real);
            register.invoke(manager, "%shadowxfp_fake_online%", 1000, fake);
            getLogger().info("TAB placeholders registered: %online% now includes virtual players.");
        } catch (Throwable ex) {
            getLogger().warning("Could not register TAB placeholders: " + ex.getMessage());
        }
    }

    private FakeData find(String name) {
        if (name == null) return null;
        return fakePlayers.get(name);
    }

    private void refreshAllViewers() {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            refreshTabHeader(viewer);
            {
                for (FakeData fake : fakePlayers.values()) {
                    if (!isFakeOnline(fake)) continue;
                    if (getConfig().getBoolean("settings.tab.enabled", true)) sendTabAdd(viewer, fake);
                    sendWaypoint(viewer, fake, true);
                }
            }
        }
    }

    private void refreshTabHeader(Player viewer) {
        // TAB owns header/footer and scoreboard when installed. Do not overwrite its UI.
        if (Bukkit.getPluginManager().isPluginEnabled("TAB")) return;
        if (!getConfig().getBoolean("settings.tab.enabled", true)) { viewer.setPlayerListHeaderFooter("", ""); return; }
        String header = color(getConfig().getString("settings.tab.header", ""));
        String footer = color(getConfig().getString("settings.tab.footer", ""));
        footer = footer.replace("%online%", String.valueOf(Bukkit.getOnlinePlayers().size() + onlineFakePlayers.size()))
                .replace("%real%", String.valueOf(Bukkit.getOnlinePlayers().size()))
                .replace("%max%", String.valueOf(Bukkit.getMaxPlayers()))
                .replace("%fake%", String.valueOf(onlineFakePlayers.size()));
        viewer.setPlayerListHeaderFooter(header, footer);
    }

    private boolean initializePacketBridge() {
        if (!Bukkit.getPluginManager().isPluginEnabled("packetevents")) {
            getLogger().warning("PacketEvents not found. ShadowXFP will run without TAB fake profiles and locator markers.");
            return false;
        }
        try {
            Class<?> bridgeClass = Class.forName(
                    "me.shadowx.shadowxfp.PacketEventsBridge", true, getClass().getClassLoader());
            packetBridge = bridgeClass.getConstructor(ShadowXFP.class).newInstance(this);
            getLogger().info("PacketEvents integration initialized.");
            return true;
        } catch (Throwable ex) {
            packetBridge = null;
            getLogger().warning("PacketEvents integration unavailable; core plugin will continue loading: " + ex);
            return false;
        }
    }

    private void initializeNmsTabBridge() {
        try {
            Class<?> bridge = Class.forName("me.shadowx.shadowxfp.NmsTabBridge", true, getClass().getClassLoader());
            nmsTabBridge = bridge.getConstructor(ShadowXFP.class).newInstance(this);
            nativeTabStatus = "initialized";
            getLogger().info("Native Paper TAB entry bridge initialized.");
        } catch (Throwable ex) {
            nmsTabBridge = null;
            Throwable cause = ex instanceof java.lang.reflect.InvocationTargetException invocation && invocation.getCause() != null ? invocation.getCause() : ex;
            nativeTabStatus = cause.getClass().getSimpleName() + ": " + String.valueOf(cause.getMessage());
            getLogger().severe("Native Paper TAB bridge unavailable: " + nativeTabStatus);
        }
    }

    private void invokePacketBridge(String method, Class<?>[] parameterTypes, Object... arguments) {
        if (packetBridge == null) return;
        try {
            packetBridge.getClass().getMethod(method, parameterTypes).invoke(packetBridge, arguments);
        } catch (ReflectiveOperationException | LinkageError ex) {
            getLogger().warning("PacketEvents " + method + " failed: " + ex.getMessage());
        }
    }

    private void sendTabAdd(Player viewer, FakeData fake) {
        if (nmsTabBridge != null) {
            try { nmsTabBridge.getClass().getMethod("add", Player.class, String.class, UUID.class)
                    .invoke(nmsTabBridge, viewer, fake.name(), fake.uuid()); return; }
            catch (Throwable ex) { getLogger().warning("Native TAB add failed for " + fake.name() + ": " + ex.getMessage()); }
        }
        invokePacketBridge("sendTabAdd", new Class<?>[]{Player.class, String.class, UUID.class}, viewer, fake.name(), fake.uuid());
    }

    private void sendWaypoint(Player viewer, FakeData fake, boolean track) {
        invokePacketBridge("sendWaypoint",
                new Class<?>[]{Player.class, String.class, UUID.class, boolean.class},
                viewer, fake.name(), fake.uuid(), track);
    }

    private void sendTabRemove(Player viewer, FakeData fake) {
        if (nmsTabBridge != null) {
            try { nmsTabBridge.getClass().getMethod("remove", Player.class, UUID.class)
                    .invoke(nmsTabBridge, viewer, fake.uuid()); return; }
            catch (Throwable ex) { getLogger().warning("Native TAB remove failed: " + ex.getMessage()); }
        }
        invokePacketBridge("sendTabRemove", new Class<?>[]{Player.class, UUID.class}, viewer, fake.uuid());
    }

    private void applyDefaultRank(FakeData fake) {
        if (!getConfig().getBoolean("settings.assign-luckperms-group", true)
                || !Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) return;
        String group = getConfig().getString("settings.default-group", "member");
        if (group == null || !group.matches("[A-Za-z0-9_-]+")) return;
        String command = "lp user " + fake.uuid() + " parent add " + group;
        // The configured group may not exist on a fresh LuckPerms installation.
        try {
            Class<?> provider = Class.forName("net.luckperms.api.LuckPermsProvider");
            Object api = provider.getMethod("get").invoke(null);
            Object manager = api.getClass().getMethod("getGroupManager").invoke(api);
            Object existing = manager.getClass().getMethod("getGroup", String.class).invoke(manager, group);
            if (existing == null) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp creategroup " + group);
            }
        } catch (Throwable ex) {
            getLogger().warning("Could not check/create LuckPerms group '" + group + "': " + ex.getMessage());
        }
        boolean dispatched = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
        if (!dispatched) {
            dispatched = Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                    "luckperms:lp user " + fake.uuid() + " parent add " + group);
        }
        if (!dispatched) getLogger().warning("Could not dispatch LuckPerms group assignment for " + fake.name()
                + ". Check that the '" + group + "' group exists.");
        // LuckPerms may finish loading the offline user asynchronously; refresh the profile after the command.
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (isFakeOnline(fake)) {
                for (Player viewer : Bukkit.getOnlinePlayers()) sendTabAdd(viewer, fake);
            }
        }, 40L);
    }

    public String getTabDisplayName(String playerName) {
        FakeData fake = find(playerName);
        String prefix = "";
        String suffix = "";
        if (fake != null && Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            try {
                Class<?> provider = Class.forName("net.luckperms.api.LuckPermsProvider");
                Object luckPerms = provider.getMethod("get").invoke(null);
                Object userManager = luckPerms.getClass().getMethod("getUserManager").invoke(luckPerms);
                Object user = userManager.getClass().getMethod("getUser", UUID.class).invoke(userManager, fake.uuid());
                if (user != null) {
                    Object cached = user.getClass().getMethod("getCachedData").invoke(user);
                    Object meta = cached.getClass().getMethod("getMetaData").invoke(cached);
                    Object p = meta.getClass().getMethod("getPrefix").invoke(meta);
                    Object s = meta.getClass().getMethod("getSuffix").invoke(meta);
                    if (p instanceof String value) prefix = value;
                    if (s instanceof String value) suffix = value;
                }
            } catch (Throwable ex) {
                getLogger().fine("LuckPerms prefix lookup for " + playerName + " unavailable: " + ex.getMessage());
            }
        }
        if (prefix.isBlank()) prefix = getConfig().getString("settings.default-rank-prefix", "&a[MEMBER] ");
        String configured = getConfig().getString("settings.tab.display-name", "%prefix%&f%player%%suffix%");
        return color(configured.replace("%prefix%", prefix).replace("%suffix%", suffix).replace("%player%", playerName));
    }

    private String formatFakeChat(FakeData fake, String message) {
        String prefix = "";
        String suffix = "";
        if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            try {
                Class<?> provider = Class.forName("net.luckperms.api.LuckPermsProvider");
                Object luckPerms = provider.getMethod("get").invoke(null);
                Object userManager = luckPerms.getClass().getMethod("getUserManager").invoke(luckPerms);
                Object user = userManager.getClass().getMethod("getUser", UUID.class).invoke(userManager, fake.uuid());
                if (user != null) {
                    Object cached = user.getClass().getMethod("getCachedData").invoke(user);
                    Object meta = cached.getClass().getMethod("getMetaData").invoke(cached);
                    Object p = meta.getClass().getMethod("getPrefix").invoke(meta);
                    Object s = meta.getClass().getMethod("getSuffix").invoke(meta);
                    if (p instanceof String value) prefix = value;
                    if (s instanceof String value) suffix = value;
                }
            } catch (Throwable ex) {
                getLogger().fine("LuckPerms chat meta lookup unavailable: " + ex.getMessage());
            }
        }
        String format = getConfig().getString("settings.chat.format", "&7%prefix%&f%player%&7%suffix&8: &f%message%");
        return color(format.replace("%prefix%", prefix).replace("%suffix%", suffix)
                .replace("%player%", fake.name()).replace("%message%", message));
    }

    private void discordNotice(String message, String discordGameChannel, FakeData fake) {
        if (!getConfig().getBoolean("settings.simulated-join-leave.discord-notifications", true)
                || !getConfig().getBoolean("settings.simulated-join-leave.discord-webhook.enabled", true)
                || !Bukkit.getPluginManager().isPluginEnabled("DiscordSRV")) return;
        try {
            Object discordSrv = Bukkit.getPluginManager().getPlugin("DiscordSRV");
            if (discordSrv == null) throw new IllegalStateException("DiscordSRV plugin instance is unavailable");
            Object jda = discordSrv.getClass().getMethod("getJda").invoke(discordSrv);
            if (jda == null) throw new IllegalStateException("DiscordSRV JDA is not ready yet");

            Object channel = null;
            String channelId = getConfig().getString("settings.simulated-join-leave.discord-channel-id", "").trim();
            if (!channelId.isEmpty()) {
                // Resolve the channel through the live JDA instance; avoid linking to JDA's
                // version-specific TextChannel class (DiscordSRV may bundle/relocate JDA).
                for (Method method : jda.getClass().getMethods()) {
                    if ((method.getName().equals("getTextChannelById") || method.getName().equals("getGuildChannelById"))
                            && method.getParameterCount() == 1 && method.getParameterTypes()[0] == String.class) {
                        channel = method.invoke(jda, channelId);
                        if (channel != null) break;
                    }
                }
            } else {
                Method destination = Arrays.stream(discordSrv.getClass().getMethods())
                        .filter(m -> m.getName().equals("getDestinationTextChannelForGameChannelName")
                                && m.getParameterCount() == 1 && m.getParameterTypes()[0] == String.class)
                        .findFirst().orElse(null);
                if (destination != null) {
                    channel = destination.invoke(discordSrv, discordGameChannel);
                    if (channel == null) channel = destination.invoke(discordSrv, "global");
                }
                if (channel == null) {
                    Method main = Arrays.stream(discordSrv.getClass().getMethods())
                            .filter(m -> m.getName().equals("getMainTextChannel") && m.getParameterCount() == 0)
                            .findFirst().orElse(null);
                    if (main != null) channel = main.invoke(discordSrv);
                }
            }
            if (channel == null) {
                getLogger().warning("DiscordSRV destination channel not found for '" + discordGameChannel
                        + "'. Set settings.simulated-join-leave.discord-channel-id or check DiscordSRV Channels mapping.");
                return;
            }

            String eventKey = discordGameChannel.equalsIgnoreCase("leave") ? "leave" : "join";
            String embedText = getConfig().getString(
                    "settings.simulated-join-leave.discord-embed." + eventKey + "-message",
                    eventKey.equals("leave") ? "%player% left the server" : "%player% joined the server")
                    .replace("%player%", fake.name());
            String playerAvatar = getConfig().getString(
                    "settings.simulated-join-leave.discord-embed.avatar-url",
                    "https://mc-heads.net/avatar/%player%/64").replace("%player%", fake.name());

            ClassLoader discordLoader = discordSrv.getClass().getClassLoader();
            Object selfUser = jda.getClass().getMethod("getSelfUser").invoke(jda);
            String botName = String.valueOf(selfUser.getClass().getMethod("getName").invoke(selfUser));
            String botAvatar = String.valueOf(selfUser.getClass().getMethod("getEffectiveAvatarUrl").invoke(selfUser));
            Object embed = null;
            if (getConfig().getBoolean("settings.simulated-join-leave.discord-embed.enabled", true)) {
                Class<?> embedBuilderClass = Class.forName("net.dv8tion.jda.api.EmbedBuilder", true, jda.getClass().getClassLoader());
                Object builder = embedBuilderClass.getConstructor().newInstance();
                String colorPath = "settings.simulated-join-leave.discord-embed." + eventKey + "-color";
                String colorValue = getConfig().getString(colorPath,
                        eventKey.equals("leave") ? "#ff0000" : "#00ff00");
                embedBuilderClass.getMethod("setColor", java.awt.Color.class).invoke(builder, java.awt.Color.decode(colorValue));
                embedBuilderClass.getMethod("setAuthor", String.class, String.class, String.class)
                        .invoke(builder, embedText, null, playerAvatar);
                embed = embedBuilderClass.getMethod("build").invoke(builder);
            }

            // Discover DiscordSRV's webhook method by the actual runtime channel/Embed types.
            // This works across DiscordSRV/JDA releases where TextChannel's classloader or
            // method signature differs, and avoids Class.forName("...TextChannel").
            Class<?> webhookUtil = Class.forName("github.scarsz.discordsrv.util.WebhookUtil", true, discordLoader);
            final Object resolvedChannel = channel;
            final Object builtEmbed = embed;
            Method deliver = Arrays.stream(webhookUtil.getMethods())
                    .filter(m -> m.getName().equals("deliverMessage") && m.getParameterCount() == 5
                            && m.getParameterTypes()[0].isInstance(resolvedChannel)
                            && m.getParameterTypes()[1] == String.class
                            && m.getParameterTypes()[2] == String.class
                            && m.getParameterTypes()[3] == String.class
                            && (builtEmbed == null || m.getParameterTypes()[4].isInstance(builtEmbed)))
                    .findFirst().orElseThrow(() -> new NoSuchMethodException(
                            "No compatible DiscordSRV WebhookUtil.deliverMessage method for runtime channel "
                                    + resolvedChannel.getClass().getName()));
            if (builtEmbed != null) deliver.invoke(null, resolvedChannel, botName, playerAvatar, "", builtEmbed);
            else deliver.invoke(null, resolvedChannel, botName, botAvatar, embedText, null);
            getLogger().info("DiscordSRV " + eventKey + " notification delivered for virtual player: " + fake.name());
        } catch (Throwable ex) {
            Throwable cause = ex instanceof java.lang.reflect.InvocationTargetException invocation
                    && invocation.getCause() != null ? invocation.getCause() : ex;
            getLogger().severe("DiscordSRV virtual " + discordGameChannel + " notification failed: "
                    + cause.getClass().getName() + ": " + cause.getMessage()
                    + ". Verify DiscordSRV bot readiness, channel mapping/ID, and Manage Webhooks permission.");
        }
    }

    private void announceJoin(FakeData fake) {
        String message = getConfig().getString("settings.simulated-join-leave.join", "&e%player% joined the game")
                .replace("%player%", fake.name());
        if (getConfig().getBoolean("settings.simulated-join-leave.broadcast", true)) broadcast(message);
        discordNotice(message, "join", fake);
    }

    private void announceLeave(FakeData fake) {
        String message = getConfig().getString("settings.simulated-join-leave.leave", "&e%player% left the game")
                .replace("%player%", fake.name());
        if (getConfig().getBoolean("settings.simulated-join-leave.broadcast", true)) broadcast(message);
        discordNotice(message, "leave", fake);
    }

    private void startTasks() {
        cancelTasks();
        if (tabSyncTask != null) tabSyncTask.cancel();
        long syncTicks = Math.max(5L, getConfig().getLong("settings.tab.sync-interval-ticks", 20L));
        tabSyncTask = Bukkit.getScheduler().runTaskTimer(this, this::syncVirtualPlayers, 20L, syncTicks);
        if (getConfig().getBoolean("settings.activity.enabled", true)) {
            long interval = Math.max(20L, getConfig().getLong("settings.activity.interval-seconds", 180L)) * 20L;
            activityTask = Bukkit.getScheduler().runTaskTimer(this, this::runRandomActivity, interval, interval);
        }
        if (getConfig().getBoolean("settings.activity.random-economy", true)) {
            long interval = Math.max(30L, getConfig().getLong("settings.activity.economy-interval-seconds", 900L)) * 20L;
            economyTask = Bukkit.getScheduler().runTaskTimer(this, this::runEconomyActivity, interval, interval);
        }
    }

    private void cancelTasks() {
        if (activityTask != null) activityTask.cancel();
        if (economyTask != null) economyTask.cancel();
        activityTask = null;
        economyTask = null;
    }

    private void syncVirtualPlayers() {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            refreshTabHeader(viewer);
            for (FakeData fake : fakePlayers.values()) {
                if (!isFakeOnline(fake)) continue;
                if (getConfig().getBoolean("settings.tab.enabled", true)) sendTabAdd(viewer, fake);
                if (packetEventsReady && getConfig().getBoolean("settings.locator.enabled", true)) sendWaypoint(viewer, fake, true);
            }
        }
    }

    private void runRandomActivity() {
        List<FakeData> list = fakePlayers.values().stream().filter(this::isFakeOnline).toList();
        if (list.isEmpty()) return;
        FakeData fake = list.get(random.nextInt(list.size()));
        if (getConfig().getBoolean("settings.activity.random-chat", true)
                && random.nextInt(100) < clamp(getConfig().getInt("settings.activity.chat-chance-percent", 35))) {
            List<String> messages = getConfig().getStringList("settings.activity.messages");
            if (!messages.isEmpty()) {
                String previous = lastActivityMessages.get(fake.name().toLowerCase(Locale.ROOT));
                List<String> choices = messages.stream().filter(line -> !line.equals(previous)).toList();
                if (choices.isEmpty()) choices = messages;
                String selected = choices.get(random.nextInt(choices.size()));
                lastActivityMessages.put(fake.name().toLowerCase(Locale.ROOT), selected);
                broadcast(formatFakeChat(fake, selected.replace("%player%", fake.name())));
            }
        }
        stats.set(key(fake) + ".playtime", stats.getLong(key(fake) + ".playtime") + Math.max(1L, getConfig().getLong("settings.activity.interval-seconds", 180L) / 60L));
        saveStats();
        if (getConfig().getBoolean("settings.activity.random-advancements", true)
                && random.nextInt(100) < clamp(getConfig().getInt("settings.activity.advancement-chance-percent", 12))) {
            List<String> advancements = getConfig().getStringList("settings.activity.advancements");
            if (!advancements.isEmpty()) {
                String id = advancements.get(random.nextInt(advancements.size()));
                stats.set(key(fake) + ".advancements", stats.getInt(key(fake) + ".advancements") + 1);
                saveStats();
                broadcast("&8[&dAdvancement&8] &b" + fake.name() + " &7has made the advancement &f[" + id + "]");
            }
        }
    }

    private void runEconomyActivity() {
        if (fakePlayers.isEmpty()) return;
        List<FakeData> list = new ArrayList<>(fakePlayers.values());
        FakeData fake = list.get(random.nextInt(list.size()));
        double min = Math.max(0.0, getConfig().getDouble("settings.activity.economy-min", 1.0));
        double max = Math.max(min, getConfig().getDouble("settings.activity.economy-max", 25.0));
        double amount = max <= min ? min : min + ThreadLocalRandom.current().nextDouble(max - min);
        String path = key(fake) + ".balance";
        stats.set(path, stats.getDouble(path) + amount);
        saveStats();
    }

    private int clamp(int value) { return Math.max(0, Math.min(100, value)); }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        for (long delay : new long[]{20L, 40L, 80L}) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (!player.isOnline()) return;
                refreshTabHeader(player);
                for (FakeData fake : fakePlayers.values()) {
                    if (!isFakeOnline(fake)) continue;
                    if (getConfig().getBoolean("settings.tab.enabled", true)) sendTabAdd(player, fake);
                    if (getConfig().getBoolean("settings.locator.enabled", true)) sendWaypoint(player, fake, true);
                }
            }, delay);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPing(PaperServerListPingEvent event) {
        if (!getConfig().getBoolean("settings.server-list.enabled", true)) return;
        if (getConfig().getBoolean("settings.server-list.include-count", true) && event.getNumPlayers() >= 0) {
            event.setNumPlayers(event.getNumPlayers() + onlineFakePlayers.size());
        }
        if (getConfig().getBoolean("settings.server-list.include-sample", true)) {
            for (FakeData fake : fakePlayers.values()) {
                if (isFakeOnline(fake)) event.getListedPlayers().add(new PaperServerListPingEvent.ListedPlayerInfo(fake.name(), fake.uuid()));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFakeTpa(PlayerCommandPreprocessEvent event) {
        if (!getConfig().getBoolean("settings.tpa.enabled", true)) return;
        String[] parts = event.getMessage().substring(1).split("\\s+");
        if (parts.length < 2) return;
        List<String> commands = getConfig().getStringList("settings.tpa.commands");
        if (commands.stream().noneMatch(cmd -> cmd.equalsIgnoreCase(parts[0]))) return;
        FakeData target = find(parts[1]);
        if (target == null || !isFakeOnline(target)) return;
        event.setCancelled(true);
        if (getConfig().getBoolean("settings.tpa.notify-sender", true)) {
            String response = getConfig().getString("settings.tpa.response",
                    "&aTeleport request successfully sent to &f%player%&a.").replace("%player%", target.name());
            event.getPlayer().sendMessage(color(response));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onTabComplete(TabCompleteEvent event) {
        if (!(event.getSender() instanceof Player)) return;
        String buffer = event.getBuffer().toLowerCase(Locale.ROOT);
        List<String> commands = getConfig().getStringList("settings.tpa.commands");
        for (String command : commands) {
            if (buffer.startsWith("/" + command.toLowerCase(Locale.ROOT) + " ")) {
                String token = buffer.substring(buffer.lastIndexOf(' ') + 1);
                for (FakeData fake : fakePlayers.values()) {
                    if (fake.name().toLowerCase(Locale.ROOT).startsWith(token)) event.getCompletions().add(fake.name());
                }
            }
        }
    }

    @EventHandler
    public void onGuiClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        String title = color(getConfig().getString("settings.gui.title", "&8ShadowXFP &7» &bVirtual Players"));
        if (!event.getView().getTitle().equals(title)) return;
        event.setCancelled(true);
        Map<Integer, String> slots = openGuis.get(player.getUniqueId());
        if (slots == null) return;
        String name = slots.get(event.getRawSlot());
        if (name != null) {
            if (event.getClick().isRightClick()) removeFake(player, name);
            else toggleFakeConnection(player, name);
            openGui(player);
        }
    }

    private void openGui(Player player) {
        int rows = Math.max(1, Math.min(6, getConfig().getInt("settings.gui.rows", 6)));
        Inventory inventory = Bukkit.createInventory(null, rows * 9,
                color(getConfig().getString("settings.gui.title", "&8ShadowXFP &7» &bVirtual Players")));
        Map<Integer, String> slots = new HashMap<>();
        int slot = 0;
        for (FakeData fake : fakePlayers.values()) {
            if (slot >= inventory.getSize() - 9) break;
            ItemStack item = new ItemStack(Material.PLAYER_HEAD);
            ItemMeta meta = item.getItemMeta();
            meta.setDisplayName(color("&b" + fake.name()));
            String state = isFakeOnline(fake) ? "&aCONNECTED" : "&cDISCONNECTED";
            meta.setLore(List.of(color("&7Status: " + state), color("&7UUID: &f" + fake.uuid()),
                    color("&eLeft-click: connect / disconnect"), color("&cRight-click: remove profile")));
            item.setItemMeta(meta);
            inventory.setItem(slot, item);
            slots.put(slot, fake.name());
            slot++;
        }
        ItemStack info = new ItemStack(Material.BOOK);
        ItemMeta infoMeta = info.getItemMeta();
        infoMeta.setDisplayName(color("&bShadowXFP"));
        infoMeta.setLore(List.of(color("&7Profiles: &f" + fakePlayers.size()),
                color("&7Connected: &a" + onlineFakePlayers.size()),
                color("&7Use &f/shadowxfp create <name> &7to add one."),
                color("&eLeft-click a head to toggle connection."), color("&cRight-click a head to remove it.")));
        info.setItemMeta(infoMeta);
        inventory.setItem(inventory.getSize() - 5, info);
        openGuis.put(player.getUniqueId(), slots);
        player.openInventory(inventory);
    }

    private void removeFake(CommandSender sender, String name) {
        FakeData fake = find(name);
        if (fake == null) { msg(sender, "messages.not-found", "&cVirtual player not found."); return; }
        boolean wasOnline = onlineFakePlayers.remove(fake.name());
        fakePlayers.remove(fake.name());
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            sendWaypoint(viewer, fake, false);
            sendTabRemove(viewer, fake);
            refreshTabHeader(viewer);
        }
        stats.set(key(fake), null);
        fakePings.remove(fake.name().toLowerCase(Locale.ROOT));
        lastActivityMessages.remove(fake.name().toLowerCase(Locale.ROOT));
        getConfig().set("skins." + fake.name(), null);
        getConfig().set("locator." + fake.name(), null);
        savePlayers();
        if (wasOnline) announceLeave(fake);
        raw(sender, getConfig().getString("messages.removed", "&aRemoved virtual player &f%player%&a.").replace("%player%", fake.name()));
    }

    private void createFake(CommandSender sender, String name) {
        if (!validName(name)) { msg(sender, "messages.invalid-name", "&cInvalid name."); return; }
        if (find(name) != null) { msg(sender, "messages.already-exists", "&eAlready exists."); return; }
        FakeData fake = new FakeData(name, uuidFor(name));
        fakePlayers.put(name, fake);
        stats.set(key(fake) + ".balance", getConfig().getDouble("settings.economy.starting-balance", 100.0));
        stats.set(key(fake) + ".advancements", 0);
        stats.set(key(fake) + ".kills", 0);
        stats.set(key(fake) + ".playtime", 0L);
        savePlayers();
        applyDefaultRank(fake);
        for (Player viewer : Bukkit.getOnlinePlayers()) refreshTabHeader(viewer);
        raw(sender, getConfig().getString("messages.created", "&aCreated virtual player &f%player%&a.").replace("%player%", fake.name()));
    }

    private void toggleFakeConnection(CommandSender sender, String name) {
        FakeData fake = find(name);
        if (fake == null) { msg(sender, "messages.not-found", "&cVirtual player not found."); return; }
        if (isFakeOnline(fake)) disconnectFake(sender, name);
        else connectFake(sender, name);
    }

    private void connectFake(CommandSender sender, String name) {
        FakeData fake = find(name);
        if (fake == null) { msg(sender, "messages.not-found", "&cVirtual player not found."); return; }
        if (isFakeOnline(fake)) { raw(sender, "&e" + fake.name() + " is already connected."); return; }
        onlineFakePlayers.add(fake.name());
        fakePings.remove(fake.name().toLowerCase(Locale.ROOT));
        savePlayers();
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (getConfig().getBoolean("settings.tab.enabled", true)) sendTabAdd(viewer, fake);
            if (packetEventsReady && getConfig().getBoolean("settings.locator.enabled", true)) sendWaypoint(viewer, fake, true);
            refreshTabHeader(viewer);
        }
        for (long delay : new long[]{2L, 10L, 20L, 40L}) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (!isFakeOnline(fake)) return;
                for (Player viewer : Bukkit.getOnlinePlayers()) {
                    if (getConfig().getBoolean("settings.tab.enabled", true)) sendTabAdd(viewer, fake);
                    if (getConfig().getBoolean("settings.locator.enabled", true)) sendWaypoint(viewer, fake, true);
                }
            }, delay);
        }
        announceJoin(fake);
        raw(sender, "&aConnected virtual player &f" + fake.name() + "&a.");
    }

    private void disconnectFake(CommandSender sender, String name) {
        FakeData fake = find(name);
        if (fake == null) { msg(sender, "messages.not-found", "&cVirtual player not found."); return; }
        if (!onlineFakePlayers.remove(fake.name())) { raw(sender, "&e" + fake.name() + " is already disconnected."); return; }
        fakePings.remove(fake.name().toLowerCase(Locale.ROOT));
        lastActivityMessages.remove(fake.name().toLowerCase(Locale.ROOT));
        savePlayers();
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            sendWaypoint(viewer, fake, false);
            sendTabRemove(viewer, fake);
            refreshTabHeader(viewer);
        }
        announceLeave(fake);
        raw(sender, "&cDisconnected virtual player &f" + fake.name() + "&c.");
    }

    private void connectAll(CommandSender sender) {
        int connected = 0;
        for (FakeData fake : new ArrayList<>(fakePlayers.values())) {
            if (isFakeOnline(fake)) continue;
            onlineFakePlayers.add(fake.name());
            fakePings.remove(fake.name().toLowerCase(Locale.ROOT));
            connected++;
            announceJoin(fake);
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if (getConfig().getBoolean("settings.tab.enabled", true)) sendTabAdd(viewer, fake);
                sendWaypoint(viewer, fake, true);
            }
        }
        if (connected > 0) {
            savePlayers();
            for (Player viewer : Bukkit.getOnlinePlayers()) refreshTabHeader(viewer);
        }
        raw(sender, connected == 0 ? "&eAll virtual profiles are already connected."
                : "&aConnected &f" + connected + "&a virtual profile(s).");
    }

    private void disconnectAll(CommandSender sender) {
        int disconnected = 0;
        for (FakeData fake : new ArrayList<>(fakePlayers.values())) {
            if (!onlineFakePlayers.remove(fake.name())) continue;
            fakePings.remove(fake.name().toLowerCase(Locale.ROOT));
            lastActivityMessages.remove(fake.name().toLowerCase(Locale.ROOT));
            disconnected++;
            announceLeave(fake);
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                sendWaypoint(viewer, fake, false);
                sendTabRemove(viewer, fake);
            }
        }
        if (disconnected > 0) {
            savePlayers();
            for (Player viewer : Bukkit.getOnlinePlayers()) refreshTabHeader(viewer);
        }
        raw(sender, disconnected == 0 ? "&eAll virtual profiles are already disconnected."
                : "&cDisconnected &f" + disconnected + "&c virtual profile(s).");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            raw(sender, "&bCommands: &fcreate <name>, connect <name>, disconnect <name>, connectall, disconnectall, remove <name>, list, chat <name> <message>, gui, stats <name>, balance <name>, deposit <name> <amount>, setbalance <name> <amount>, top [balance|advancements|playtime], advancement <name> <id>, skin <name> <texture-value> [signature], locator <name> [x y z], unlocator <name>, set <config.path> <value>, toggle <settings.path>, reload, info");
            return true;
        }
        if (!sender.hasPermission("shadowxfp.admin") && !args[0].equalsIgnoreCase("list")
                && !args[0].equalsIgnoreCase("top") && !args[0].equalsIgnoreCase("balance")) {
            msg(sender, "messages.no-permission", "&cYou don't have permission.");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "create" -> {
                if (args.length < 2) { msg(sender, "messages.usage", "&7Use /shadowxfp create <name>"); return true; }
                createFake(sender, args[1]);
            }
            case "connect", "join" -> {
                if (args.length < 2) { raw(sender, "&cUsage: /shadowxfp connect <name>"); return true; }
                connectFake(sender, args[1]);
            }
            case "disconnect", "leave" -> {
                if (args.length < 2) { raw(sender, "&cUsage: /shadowxfp disconnect <name>"); return true; }
                disconnectFake(sender, args[1]);
            }
            case "connectall" -> connectAll(sender);
            case "disconnectall" -> disconnectAll(sender);
            case "remove" -> {
                if (args.length < 2) { raw(sender, "&cUsage: /shadowxfp remove <name>"); return true; }
                removeFake(sender, args[1]);
            }
            case "list" -> {
                if (fakePlayers.isEmpty()) { msg(sender, "messages.empty", "&7No virtual players."); return true; }
                raw(sender, "&bVirtual players (&f" + fakePlayers.size() + "&b): &f" + String.join(", ", fakePlayers.keySet()));
            }
            case "chat" -> {
                if (args.length < 3) { raw(sender, "&cUsage: /shadowxfp chat <name> <message>"); return true; }
                FakeData fake = find(args[1]);
                if (fake == null) { msg(sender, "messages.not-found", "&cNot found."); return true; }
                if (!isFakeOnline(fake)) { raw(sender, "&c" + fake.name() + " is disconnected; chat is paused."); return true; }
                broadcast(formatFakeChat(fake, String.join(" ", Arrays.copyOfRange(args, 2, args.length))));
            }
            case "gui" -> {
                if (sender instanceof Player player) openGui(player);
                else raw(sender, "&cOnly players can open the GUI.");
            }
            case "stats" -> {
                if (args.length < 2) { raw(sender, "&cUsage: /shadowxfp stats <name>"); return true; }
                FakeData fake = find(args[1]);
                if (fake == null) { msg(sender, "messages.not-found", "&cNot found."); return true; }
                raw(sender, "&bStats for " + fake.name());
                raw(sender, "&7Balance: &a" + String.format(Locale.US, "%.2f", stats.getDouble(key(fake) + ".balance")));
                raw(sender, "&7Advancements: &f" + stats.getInt(key(fake) + ".advancements"));
                raw(sender, "&7Simulated playtime: &f" + stats.getLong(key(fake) + ".playtime") + " minutes");
            }
            case "balance" -> {
                if (args.length < 2) { raw(sender, "&cUsage: /shadowxfp balance <name>"); return true; }
                FakeData fake = find(args[1]);
                if (fake == null) { msg(sender, "messages.not-found", "&cNot found."); return true; }
                raw(sender, "&b" + fake.name() + " balance: &a" + String.format(Locale.US, "%.2f", stats.getDouble(key(fake) + ".balance")));
            }
            case "deposit", "setbalance" -> {
                if (args.length < 3) { raw(sender, "&cUsage: /shadowxfp " + args[0] + " <name> <amount>"); return true; }
                FakeData fake = find(args[1]);
                if (fake == null) { msg(sender, "messages.not-found", "&cNot found."); return true; }
                try {
                    double amount = Double.parseDouble(args[2]);
                    if (!Double.isFinite(amount) || amount < 0) throw new NumberFormatException();
                    String path = key(fake) + ".balance";
                    stats.set(path, args[0].equalsIgnoreCase("deposit") ? stats.getDouble(path) + amount : amount);
                    saveStats();
                    raw(sender, "&aUpdated &f" + fake.name() + "&a balance: &f" + String.format(Locale.US, "%.2f", stats.getDouble(path)));
                } catch (NumberFormatException ex) { raw(sender, "&cEnter a valid non-negative number."); }
            }
            case "top" -> {
                String metric = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "balance";
                if (!Set.of("balance", "advancements", "playtime").contains(metric)) {
                    raw(sender, "&cChoose balance, advancements or playtime.");
                    return true;
                }
                List<FakeData> sorted = new ArrayList<>(fakePlayers.values());
                sorted.sort(Comparator.comparingDouble((FakeData fake) -> switch (metric) {
                    case "advancements" -> stats.getInt(key(fake) + ".advancements");
                    case "playtime" -> stats.getLong(key(fake) + ".playtime");
                    default -> stats.getDouble(key(fake) + ".balance");
                }).reversed());
                raw(sender, "&b&lShadowXFP " + metric + " leaderboard");
                int rank = 1;
                for (FakeData fake : sorted.stream().limit(10).toList()) {
                    double value = switch (metric) {
                        case "advancements" -> stats.getInt(key(fake) + ".advancements");
                        case "playtime" -> stats.getLong(key(fake) + ".playtime");
                        default -> stats.getDouble(key(fake) + ".balance");
                    };
                    String suffix = metric.equals("balance") ? "" : metric.equals("playtime") ? " min" : "";
                    raw(sender, "&7#" + rank++ + " &b" + fake.name() + " &8» &a" + String.format(Locale.US, "%.2f", value) + suffix);
                }
            }
            case "advancement" -> {
                if (args.length < 3) { raw(sender, "&cUsage: /shadowxfp advancement <name> <advancement-id>"); return true; }
                FakeData fake = find(args[1]);
                if (fake == null) { msg(sender, "messages.not-found", "&cNot found."); return true; }
                stats.set(key(fake) + ".advancements", stats.getInt(key(fake) + ".advancements") + 1);
                saveStats();
                broadcast("&8[&dAdvancement&8] &b" + fake.name() + " &7has made the advancement &f[" + args[2] + "]");
            }
            case "skin" -> {
                if (args.length < 3) { raw(sender, "&cUsage: /shadowxfp skin <name> <texture-value> [signature]"); return true; }
                FakeData fake = find(args[1]);
                if (fake == null) { msg(sender, "messages.not-found", "&cNot found."); return true; }
                getConfig().set("skins." + fake.name() + ".value", args[2]);
                getConfig().set("skins." + fake.name() + ".signature", args.length >= 4 ? args[3] : "");
                saveConfig();
                if (isFakeOnline(fake)) for (Player viewer : Bukkit.getOnlinePlayers()) {
                    sendTabRemove(viewer, fake);
                    sendTabAdd(viewer, fake);
                }
                raw(sender, "&aSkin texture saved for &f" + fake.name() + "&a. Reconnect clients if it does not refresh.");
            }
            case "locator" -> {
                if (args.length != 2 && args.length != 3 && args.length != 4 && args.length != 5 && args.length != 6) { raw(sender, "&cUsage: /shadowxfp locator <name> [x y z] | world <world> | <world> <x> <y> <z>"); return true; }
                FakeData fake = find(args[1]);
                if (fake == null) { msg(sender, "messages.not-found", "&cNot found."); return true; }
                try {
                    String path = "locator." + fake.name();
                    if (args.length == 2) {
                        if (!(sender instanceof Player player)) { raw(sender, "&cConsole must provide coordinates: locator <name> <x> <y> <z>"); return true; }
                        getConfig().set(path + ".x", player.getLocation().getBlockX());
                        getConfig().set(path + ".y", player.getLocation().getBlockY());
                        getConfig().set(path + ".z", player.getLocation().getBlockZ());
                        getConfig().set(path + ".world", player.getWorld().getName());
                    } else if (args.length == 4 && args[2].equalsIgnoreCase("world")) {
                        org.bukkit.World targetWorld = Bukkit.getWorld(args[3]);
                        if (targetWorld == null) { raw(sender, "&cWorld not found: " + args[3]); return true; }
                        getConfig().set(path + ".world", targetWorld.getName());
                    } else if (args.length == 3 && Bukkit.getWorld(args[2]) != null) {
                        getConfig().set(path + ".world", Bukkit.getWorld(args[2]).getName());
                    } else if (args.length == 5) {
                        getConfig().set(path + ".x", Integer.parseInt(args[2]));
                        getConfig().set(path + ".y", Integer.parseInt(args[3]));
                        getConfig().set(path + ".z", Integer.parseInt(args[4]));
                        if (sender instanceof Player player) getConfig().set(path + ".world", player.getWorld().getName());
                    } else if (args.length == 6) {
                        org.bukkit.World targetWorld = Bukkit.getWorld(args[2]);
                        if (targetWorld == null) { raw(sender, "&cWorld not found: " + args[2]); return true; }
                        getConfig().set(path + ".world", targetWorld.getName());
                        getConfig().set(path + ".x", Integer.parseInt(args[3]));
                        getConfig().set(path + ".y", Integer.parseInt(args[4]));
                        getConfig().set(path + ".z", Integer.parseInt(args[5]));
                    } else {
                        raw(sender, "&cUsage: /shadowxfp locator <name> [x y z] | world <world> | <world> <x> <y> <z>");
                        return true;
                    }
                    saveConfig();
                    for (Player viewer : Bukkit.getOnlinePlayers()) sendWaypoint(viewer, fake, true);
                    raw(sender, "&aVirtual locator marker updated for &f" + fake.name());
                } catch (NumberFormatException ex) { raw(sender, "&cCoordinates must be whole numbers."); }
            }
            case "unlocator" -> {
                if (args.length < 2) { raw(sender, "&cUsage: /shadowxfp unlocator <name>"); return true; }
                FakeData fake = find(args[1]);
                if (fake == null) { msg(sender, "messages.not-found", "&cNot found."); return true; }
                for (Player viewer : Bukkit.getOnlinePlayers()) sendWaypoint(viewer, fake, false);
                getConfig().set("locator." + fake.name(), null);
                saveConfig();
                raw(sender, "&aVirtual locator marker removed for &f" + fake.name());
            }
            case "set" -> {
                if (args.length < 3) { raw(sender, "&cUsage: /shadowxfp set <config.path> <value>"); return true; }
                String path = args[1];
                if (!path.startsWith("settings.") && !path.startsWith("skins.") && !path.startsWith("locator.")) {
                    raw(sender, "&cOnly settings.*, skins.* and locator.* paths can be changed."); return true;
                }
                String value = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
                Object parsed = value;
                if (value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false")) parsed = Boolean.parseBoolean(value);
                else {
                    try { parsed = Integer.parseInt(value); }
                    catch (NumberFormatException ignored) {
                        try { parsed = Double.parseDouble(value); } catch (NumberFormatException ignoredAgain) { }
                    }
                }
                getConfig().set(path, parsed);
                saveConfig();
                reloadConfig();
                startTasks();
                refreshAllViewers();
                raw(sender, "&aUpdated &f" + path + "&a.");
            }
            case "toggle" -> {
                if (args.length != 2 || !args[1].startsWith("settings.")) { raw(sender, "&cUsage: /shadowxfp toggle settings.<path>"); return true; }
                String path = args[1];
                boolean next = !getConfig().getBoolean(path, false);
                getConfig().set(path, next);
                saveConfig();
                reloadConfig();
                startTasks();
                refreshAllViewers();
                raw(sender, "&a" + path + " = " + next);
            }
            case "reload" -> {
                reloadConfig();
                loadPlayers();
                startTasks();
                refreshAllViewers();
                raw(sender, "&aConfiguration and virtual player data reloaded.");
            }
            case "info" -> {
                raw(sender, "&bShadowXFP &7v" + getDescription().getVersion());
                raw(sender, "&7Virtual profiles: &f" + fakePlayers.size());
                raw(sender, "&7TAB plugin: " + (Bukkit.getPluginManager().isPluginEnabled("TAB") ? "&a" + Bukkit.getPluginManager().getPlugin("TAB").getDescription().getVersion() : "&cnot installed"));
                raw(sender, "&7Native Paper TAB bridge: " + (nmsTabBridge != null ? "&aready" : "&cFAILED: " + nativeTabStatus));
                raw(sender, "&7PacketEvents locator: " + (packetEventsReady ? "&aenabled" : "&cnot installed/unavailable"));
                raw(sender, "&7DiscordSRV: " + (Bukkit.getPluginManager().isPluginEnabled("DiscordSRV") ? "&aenabled" : "&cnot installed"));
                raw(sender, "&7Connected virtual profiles: &f" + onlineFakePlayers.size());
                raw(sender, "&7PlaceholderAPI: " + (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI") ? "&aenabled" : "&cnot installed"));
                raw(sender, "&7Virtual records are not Bukkit Player entities and cannot physically move or teleport.");
            }
            default -> raw(sender, "&cUnknown subcommand. Use /shadowxfp help");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return partial(List.of("help", "create", "connect", "disconnect", "connectall", "disconnectall", "remove", "join", "leave", "list", "chat", "gui", "stats", "balance", "deposit", "setbalance", "top", "advancement", "skin", "locator", "unlocator", "set", "toggle", "reload", "info"), args[0]);
        if (args.length == 2 && Set.of("connect", "disconnect", "remove", "join", "leave", "chat", "stats", "balance", "deposit", "setbalance", "advancement", "skin", "locator", "unlocator").contains(args[0].toLowerCase(Locale.ROOT)))
            return partial(new ArrayList<>(fakePlayers.keySet()), args[1]);
        return Collections.emptyList();
    }

    private List<String> partial(List<String> values, String token) {
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(token.toLowerCase(Locale.ROOT))).collect(Collectors.toList());
    }
}
