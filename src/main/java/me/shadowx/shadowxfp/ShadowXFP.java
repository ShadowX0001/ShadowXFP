package me.shadowx.shadowxfp;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerListPingEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

public final class ShadowXFP extends JavaPlugin implements Listener {
    private final Set<String> fakePlayers = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Random random = new Random();
    private BukkitTask activityTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadFakePlayers();
        Bukkit.getPluginManager().registerEvents(this, this);
        startActivityTask();
        refreshTab();
        getLogger().info("ShadowXFP enabled with " + fakePlayers.size() + " virtual player(s).");
    }

    @Override
    public void onDisable() {
        if (activityTask != null) activityTask.cancel();
        saveFakePlayers();
        for (org.bukkit.entity.Player player : Bukkit.getOnlinePlayers()) {
            player.setPlayerListHeaderFooter("", "");
        }
    }

    private void loadFakePlayers() {
        fakePlayers.clear();
        if (!getConfig().getBoolean("settings.persist-players", true)) return;
        List<String> names = getConfig().getStringList("players");
        for (String name : names) if (validName(name)) fakePlayers.add(name);
    }

    private void saveFakePlayers() {
        if (!getConfig().getBoolean("settings.persist-players", true)) return;
        getConfig().set("players", new ArrayList<>(fakePlayers));
        saveConfig();
    }

    private boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9_]{3,16}");
    }

    private String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }

    private String prefix() {
        return color(getConfig().getString("messages.prefix", "&8[&bShadowXFP&8] &r"));
    }

    private void send(CommandSender sender, String message) {
        sender.sendMessage(prefix() + color(message));
    }

    private void broadcast(String message) {
        Bukkit.broadcastMessage(color(message));
    }

    private void refreshTab() {
        if (!getConfig().getBoolean("settings.tab-header-enabled", true)) return;
        for (org.bukkit.entity.Player player : Bukkit.getOnlinePlayers()) {
            String header = color(getConfig().getString("settings.tab-header", ""));
            String footer = color(getConfig().getString("settings.tab-footer", ""));
            footer = footer.replace("%online%", String.valueOf(Bukkit.getOnlinePlayers().size()))
                    .replace("%max%", String.valueOf(Bukkit.getMaxPlayers()))
                    .replace("%fake%", String.valueOf(fakePlayers.size()));
            player.setPlayerListHeaderFooter(header, footer);
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTask(this, this::refreshTab);
    }

    @EventHandler
    public void onServerPing(ServerListPingEvent event) {
        if (!getConfig().getBoolean("settings.include-fakes-in-server-list-count", true)) return;
        event.setNumPlayers(event.getNumPlayers() + fakePlayers.size());
    }

    private void startActivityTask() {
        if (activityTask != null) activityTask.cancel();
        if (!getConfig().getBoolean("settings.activity.enabled", true)) return;
        long seconds = Math.max(15, getConfig().getLong("settings.activity.interval-seconds", 180));
        activityTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (fakePlayers.isEmpty()) return;
            if (!getConfig().getBoolean("settings.activity.random-chat", true)) return;
            int chance = Math.max(0, Math.min(100, getConfig().getInt("settings.activity.random-chat-chance-percent", 35)));
            if (random.nextInt(100) >= chance) return;
            List<String> messages = getConfig().getStringList("settings.activity.messages");
            if (messages.isEmpty()) return;
            List<String> names = new ArrayList<>(fakePlayers);
            String name = names.get(random.nextInt(names.size()));
            String message = messages.get(random.nextInt(messages.size())).replace("%player%", name);
            broadcast(message);
        }, seconds * 20L, seconds * 20L);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("shadowxfp.admin") && !(args.length > 0 && args[0].equalsIgnoreCase("list"))) {
            send(sender, "&cYou don't have permission.");
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            send(sender, "&bCommands: &fcreate <name>, remove <name>, list, chat <name> <message>, join <name>, leave <name>, reload, info");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "create" -> {
                if (args.length < 2 || !validName(args[1])) { send(sender, "&cUsage: /shadowxfp create <3-16 char name>"); return true; }
                if (!fakePlayers.add(args[1])) { send(sender, "&eThat virtual player already exists."); return true; }
                saveFakePlayers(); refreshTab();
                if (getConfig().getBoolean("settings.join-leave.broadcast", true))
                    broadcast(getConfig().getString("settings.join-leave.join-message", "&a%player% joined.").replace("%player%", args[1]));
                send(sender, "&aCreated virtual player &f" + args[1] + "&a.");
            }
            case "remove" -> {
                if (args.length < 2) { send(sender, "&cUsage: /shadowxfp remove <name>"); return true; }
                String found = findName(args[1]);
                if (found == null) { send(sender, "&cVirtual player not found."); return true; }
                fakePlayers.remove(found); saveFakePlayers(); refreshTab();
                if (getConfig().getBoolean("settings.join-leave.broadcast", true))
                    broadcast(getConfig().getString("settings.join-leave.leave-message", "&c%player% left.").replace("%player%", found));
                send(sender, "&aRemoved virtual player &f" + found + "&a.");
            }
            case "join" -> {
                if (args.length < 2 || !validName(args[1])) { send(sender, "&cUsage: /shadowxfp join <name>"); return true; }
                if (!fakePlayers.add(args[1])) { send(sender, "&eAlready active."); return true; }
                saveFakePlayers(); refreshTab();
                broadcast(getConfig().getString("settings.join-leave.join-message", "&a%player% joined.").replace("%player%", args[1]));
                send(sender, "&aVirtual join simulated.");
            }
            case "leave" -> {
                if (args.length < 2) { send(sender, "&cUsage: /shadowxfp leave <name>"); return true; }
                String found = findName(args[1]);
                if (found == null) { send(sender, "&cVirtual player not found."); return true; }
                fakePlayers.remove(found); saveFakePlayers(); refreshTab();
                broadcast(getConfig().getString("settings.join-leave.leave-message", "&c%player% left.").replace("%player%", found));
                send(sender, "&aVirtual leave simulated.");
            }
            case "list" -> send(sender, "&bVirtual players (&f" + fakePlayers.size() + "&b): &f" + (fakePlayers.isEmpty() ? "none" : String.join(", ", fakePlayers)));
            case "chat" -> {
                if (args.length < 3) { send(sender, "&cUsage: /shadowxfp chat <name> <message>"); return true; }
                String found = findName(args[1]);
                if (found == null) { send(sender, "&cVirtual player not found."); return true; }
                String message = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                broadcast("&7[&b" + found + "&7] &f" + message);
            }
            case "reload" -> {
                reloadConfig(); loadFakePlayers(); startActivityTask(); refreshTab();
                send(sender, "&aConfiguration reloaded.");
            }
            case "info" -> {
                send(sender, "&bShadowXFP &7v" + getDescription().getVersion());
                send(sender, "&7Virtual players: &f" + fakePlayers.size());
                send(sender, "&7These are simulated records, not real Player entities or network connections.");
            }
            default -> send(sender, "&cUnknown subcommand. Use /shadowxfp help");
        }
        return true;
    }

    private String findName(String input) {
        for (String name : fakePlayers) if (name.equalsIgnoreCase(input)) return name;
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return partial(List.of("help", "create", "remove", "join", "leave", "list", "chat", "reload", "info"), args[0]);
        if (args.length == 2 && Set.of("remove", "leave", "chat").contains(args[0].toLowerCase(Locale.ROOT)))
            return partial(new ArrayList<>(fakePlayers), args[1]);
        return Collections.emptyList();
    }

    private List<String> partial(List<String> values, String token) {
        List<String> out = new ArrayList<>();
        for (String value : values) if (value.toLowerCase(Locale.ROOT).startsWith(token.toLowerCase(Locale.ROOT))) out.add(value);
        return out;
    }
}
