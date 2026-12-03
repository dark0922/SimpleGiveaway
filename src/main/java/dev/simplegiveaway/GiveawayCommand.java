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
            "gremove", "remove",
            "gtest", "test");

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
                Help.show(sender, manager, null);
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
            case "help", "?" -> Help.show(sender, manager, rest.length > 0 ? rest[0] : null);
            case "utilities", "utils" -> Help.show(sender, manager, "2");
            case "hud" -> {
                if (!has(sender, "giveaway.admin")) return true;
                manager.hudDiagnostics(sender);
            }
            case "reload" -> {
                if (!has(sender, "giveaway.admin")) return true;
                plugin.reloadConfig();
                List<String> notes = ConfigUpdater.run(plugin);
                msg.send(sender, "reloaded");
                for (String note : notes) {
                    sender.sendMessage(net.kyori.adventure.text.Component.text("[Giveaway] " + note,
                            net.kyori.adventure.text.format.NamedTextColor.YELLOW));
                }
            }
            case "test" -> {
                if (!has(sender, "giveaway.admin")) return true;
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "players-only");
                    return true;
                }
                // /giveaway test [entries] [beam]   (defaults: 10 entries, random beam)
                int count = 10;
                String beamKey = "random";
                int next = 0;
                if (rest.length > 0) {
                    try {
                        count = Integer.parseInt(rest[0]);
                        next = 1;
                    } catch (NumberFormatException ignored) {
                        // no number given: the first word is the beam
                    }
                }
                if (rest.length > next) {
                    beamKey = rest[next];
                    if (BeamStyles.find(beamKey) == null && !beamKey.equalsIgnoreCase("random")
                            && !beamKey.equalsIgnoreCase("default")) {
                        msg.send(sender, "beam-unknown", "beam", beamKey);
                        return true;
                    }
                }
                manager.test(player, Math.max(2, Math.min(60, count)), null, beamKey);
            }
            case "beam" -> {
                if (!has(sender, "giveaway.admin")) return true;
                if (rest.length == 0) {
                    msg.send(sender, "beam-list", "current", String.valueOf(plugin.getConfig().getString("wheel.beam", "random")),
                            "count", String.valueOf(BeamStyles.count()));
                    return true;
                }
                String key = rest[0].toLowerCase(Locale.ROOT);
                if (BeamStyles.find(key) == null && !key.equals("random") && !key.equals("default")) {
                    msg.send(sender, "beam-unknown", "beam", rest[0]);
                    return true;
                }
                plugin.getConfig().set("wheel.beam", BeamStyles.find(key) != null ? BeamStyles.find(key).name() : key);
                plugin.saveConfig();
                msg.send(sender, "beam-set", "beam", key);
            }
            case "block" -> {
                if (!has(sender, "giveaway.admin")) return true;
                List<String> keys = CenterBlock.keys(plugin, plugin.getConfig());
                if (rest.length == 0) {
                    msg.send(sender, "block-list", "current", String.valueOf(plugin.getConfig().getString("wheel.center-block", "random")),
                            "blocks", String.join(", ", keys) + ", random, none");
                    return true;
                }
                String key = CenterBlock.normalize(rest[0]);
                if (!keys.contains(key) && !key.equals("random") && !key.equals("none")) {
                    msg.send(sender, "block-unknown", "block", rest[0], "blocks", String.join(", ", keys) + ", random, none");
                    return true;
                }
                plugin.getConfig().set("wheel.center-block", key);
                plugin.saveConfig();
                msg.send(sender, "block-set", "block", key);
            }
            default -> Help.show(sender, manager, null);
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
        if (name.equals("gtest")) { // /gtest <entries> [beam] completes like /giveaway test <entries> [beam]
            name = "giveaway";
            String[] shifted = new String[args.length + 1];
            shifted[0] = "test";
            System.arraycopy(args, 0, shifted, 1, args.length);
            args = shifted;
        }
        List<String> out = new ArrayList<>();
        if (name.equals("giveaway") && args.length == 1) {
            out.add("help");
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
                out.add("hud");
                out.add("utilities");
                out.add("test");
                out.add("block");
                out.add("beam");
            }
            return filter(out, args[0]);
        }
        if (name.equals("giveaway") && sender.hasPermission("giveaway.admin") && args.length >= 2) {
            if (args[0].equalsIgnoreCase("block") && args.length == 2) {
                List<String> blocks = new ArrayList<>(CenterBlock.keys(plugin, plugin.getConfig()));
                blocks.add("random");
                blocks.add("none");
                return filter(blocks, args[1]);
            }
            if (args[0].equalsIgnoreCase("test") && args.length <= 3) {
                List<String> opts = new ArrayList<>();
                if (args.length == 2) {
                    opts.addAll(List.of("10", "20", "30"));
                }
                if (args.length == 3 || args.length == 2) {
                    opts.addAll(BeamStyles.names());
                }
                return filter(opts, args[args.length - 1]);
            }
        }
        if (name.equals("giveaway") && args.length == 2 && args[0].equalsIgnoreCase("beam")
                && sender.hasPermission("giveaway.admin")) {
            List<String> beams = BeamStyles.names();
            beams.add("random");
            beams.add("default");
            return filter(beams, args[1]);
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
