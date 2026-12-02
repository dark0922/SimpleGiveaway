package dev.simplegiveaway;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Routes /giveaway <sub> and the short aliases (/gstart, /genter, ...). The short aliases are
 * separate commands in plugin.yml, so none of them is /join or /leave.
 */
public final class GiveawayCommand implements TabExecutor {
    private static final Map<String, String> ALIASES = Map.of(
            "gstart", "start",
            "genter", "enter",
            "gwithdraw", "withdraw",
            "gstatus", "status",
            "gclose", "close",
            "gcancel", "cancel",
            "gremove", "remove");

    private final SimpleGiveawayPlugin plugin;

    public GiveawayCommand(SimpleGiveawayPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        Msg msg = plugin.msg();
        GiveawayManager manager = plugin.manager();

        String name = command.getName().toLowerCase(Locale.ROOT);
        String sub;
        String[] rest;
        if (name.equals("giveaway")) {
            if (args.length == 0) {
                msg.send(sender, "help");
                return true;
            }
            sub = args[0].toLowerCase(Locale.ROOT);
            rest = Arrays.copyOfRange(args, 1, args.length);
        } else {
            sub = ALIASES.getOrDefault(name, "");
            rest = args;
        }

        switch (sub) {
            case "start" -> {
                if (!has(sender, "giveaway.host")) return true;
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "players-only");
                    return true;
                }
                String prize = String.join(" ", rest).trim();
                if (prize.length() > 80) {
                    prize = prize.substring(0, 80);
                }
                manager.start(player, prize);
            }
            case "enter" -> {
                if (!has(sender, "giveaway.enter")) return true;
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "players-only");
                    return true;
                }
                manager.enter(player);
            }
            case "withdraw" -> {
                if (!has(sender, "giveaway.enter")) return true;
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "players-only");
                    return true;
                }
                manager.withdraw(player);
            }
            case "status" -> {
                if (!has(sender, "giveaway.enter")) return true;
                manager.status(sender);
            }
            case "close" -> manager.close(sender);
            case "cancel" -> manager.cancel(sender);
            case "remove" -> {
                if (rest.length == 0) {
                    sender.sendMessage("/gremove <player>");
                    return true;
                }
                manager.remove(sender, rest[0]);
            }
            case "reload" -> {
                if (!has(sender, "giveaway.admin")) return true;
                plugin.reloadConfig();
                msg.send(sender, "reloaded");
            }
            case "test" -> {
                if (!has(sender, "giveaway.admin")) return true;
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "players-only");
                    return true;
                }
                int count = 10;
                if (rest.length > 0) {
                    try {
                        count = Integer.parseInt(rest[0]);
                    } catch (NumberFormatException ignored) {
                        // keep the default
                    }
                }
                manager.test(player, Math.max(2, Math.min(60, count)));
            }
            default -> msg.send(sender, "help");
        }
        return true;
    }

    private boolean has(CommandSender sender, String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }
        plugin.msg().send(sender, "no-permission");
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        if (name.equals("giveaway") && args.length == 1) {
            out.add("enter");
            out.add("withdraw");
            out.add("status");
            if (sender.hasPermission("giveaway.host")) out.add("start");
            if (sender.hasPermission("giveaway.host") || sender.hasPermission("giveaway.manage")) {
                out.add("close");
                out.add("cancel");
                out.add("remove");
            }
            if (sender.hasPermission("giveaway.admin")) {
                out.add("reload");
                out.add("test");
            }
            return filter(out, args[0]);
        }
        boolean removeContext = (name.equals("giveaway") && args.length == 2 && args[0].equalsIgnoreCase("remove"))
                || (name.equals("gremove") && args.length == 1);
        if (removeContext) {
            return filter(plugin.manager().entryNames(), args[args.length - 1]);
        }
        return List.of();
    }

    private static List<String> filter(List<String> options, String typed) {
        String lower = typed.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lower)) {
                out.add(option);
            }
        }
        return out;
    }
}
