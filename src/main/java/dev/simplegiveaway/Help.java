package dev.simplegiveaway;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.List;

/**
 * /giveaway and /giveaway help. Page 1 is what every player sees (status + player commands).
 * Staff get more pages: utility/testing commands (giveaway.admin) and host commands (giveaway.host / giveaway.manage).
 */
public final class Help {
    private Help() {
    }

    private enum Page {PLAYERS, UTILITY, HOST}

    /** One command line. fill = what a click does; run = click runs it, otherwise it only fills the chat box. */
    private record Cmd(String shown, String alias, String description, String fill, boolean run) {
    }

    private static List<Page> pagesFor(CommandSender sender) {
        List<Page> pages = new ArrayList<>();
        pages.add(Page.PLAYERS);
        if (sender.hasPermission("giveaway.admin")) {
            pages.add(Page.UTILITY);
        }
        if (sender.hasPermission("giveaway.host") || sender.hasPermission("giveaway.manage")) {
            pages.add(Page.HOST);
        }
        return pages;
    }

    private static String title(Page page) {
        return switch (page) {
            case PLAYERS -> "Player Commands";
            case UTILITY -> "Utility Commands";
            case HOST -> "Host Commands";
        };
    }

    private static String subtitle(Page page) {
        return switch (page) {
            case PLAYERS -> "What everyone can use. Click a command to run it.";
            case UTILITY -> "Testing tools: fake entrants, only you see it. Click to run or fill the chat box.";
            case HOST -> "For the host (or a manager). Click to fill the chat box.";
        };
    }

    private static List<Cmd> commands(Page page) {
        return switch (page) {
            case PLAYERS -> List.of(
                    new Cmd("/giveaway", "/giveaway help", "Shows the active giveaway and this menu", "/giveaway", true),
                    new Cmd("/giveaway enter", "/genter", "Join the active giveaway", "/giveaway enter", true),
                    new Cmd("/giveaway withdraw", "/gwithdraw", "Leave it (until entries lock)", "/giveaway withdraw", true),
                    new Cmd("/giveaway status", "/gstatus", "Quick status check without the menu", "/giveaway status", true));
            case UTILITY -> List.of(
                    new Cmd("/giveaway test", "/gtest", "Full test run: HUD, countdown, lock sound, wheel (10 entrants, random beam)", "/giveaway test", true),
                    new Cmd("/giveaway test <entries> [beam]", "/gtest", "Pick the entrants and beam, e.g. /giveaway test 20 ender_fan", "/giveaway test 20 ", false),
                    new Cmd("/giveaway beam [name|random|default]", null, "Show or set the beam style (Tab lists them all)", "/giveaway beam ", false),
                    new Cmd("/giveaway block [name|random|none]", null, "Show or set the middle block", "/giveaway block ", false),
                    new Cmd("/giveaway hud", null, "HUD check: status + a sample action bar sent to you", "/giveaway hud", true),
                    new Cmd("/giveaway reload", null, "Reload and auto-update config.yml", "/giveaway reload", true));
            case HOST -> List.of(
                    new Cmd("/giveaway start [prize]", "/gstart", "Start a giveaway and become the host. The queue auto-closes after the timer on your HUD", "/giveaway start ", false),
                    new Cmd("/giveaway close", "/gclose", "Start the countdown now; entries lock, then the wheel spins", "/giveaway close", false),
                    new Cmd("/giveaway cancel", "/gcancel", "Cancel it before the wheel spins", "/giveaway cancel", false),
                    new Cmd("/giveaway remove <player>", "/gremove", "Remove an entrant from the giveaway", "/giveaway remove ", false));
        };
    }

    public static void show(CommandSender sender, GiveawayManager manager, String pageArg) {
        List<Page> pages = pagesFor(sender);
        int page = 1;
        if (pageArg != null) {
            try {
                page = Integer.parseInt(pageArg);
            } catch (NumberFormatException ignored) {
                // not a number: first page
            }
        }
        page = Math.max(1, Math.min(pages.size(), page));
        Page current = pages.get(page - 1);

        Component header = Component.text("-------- ", NamedTextColor.DARK_GRAY)
                .append(Component.text("Giveaway", NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.text(" - " + title(current), NamedTextColor.GOLD));
        if (pages.size() > 1) {
            header = header.append(Component.text("  (" + page + "/" + pages.size() + ")", NamedTextColor.GRAY));
        }
        sender.sendMessage(header.append(Component.text(" --------", NamedTextColor.DARK_GRAY)));

        if (current == Page.PLAYERS) {
            String[] info = manager.statusInfo(sender);
            if (info == null) {
                sender.sendMessage(Component.text("○ ", NamedTextColor.GRAY)
                        .append(Component.text("No giveaway is running right now.", NamedTextColor.GRAY)));
            } else {
                sender.sendMessage(Component.text("● ", NamedTextColor.GREEN)
                        .append(Component.text("Giveaway active", NamedTextColor.GREEN))
                        .append(Component.text("  Host ", NamedTextColor.GRAY)).append(Component.text(info[1], NamedTextColor.WHITE))
                        .append(Component.text(" | Prize ", NamedTextColor.GRAY)).append(Component.text(info[2], NamedTextColor.WHITE))
                        .append(Component.text(" | Entries ", NamedTextColor.GRAY)).append(Component.text(info[3], NamedTextColor.GOLD))
                        .append(Component.text(" | ", NamedTextColor.GRAY)).append(Component.text(info[0], NamedTextColor.YELLOW)));
            }
        }
        sender.sendMessage(Component.text(subtitle(current), NamedTextColor.DARK_GRAY, TextDecoration.ITALIC));

        for (Cmd cmd : commands(current)) {
            Component line = Component.text(cmd.shown(), NamedTextColor.AQUA);
            if (cmd.alias() != null) {
                line = line.append(Component.text("  or ", NamedTextColor.DARK_GRAY))
                        .append(Component.text(cmd.alias(), NamedTextColor.GREEN));
            }
            line = line.append(Component.text("\n   " + cmd.description(), NamedTextColor.GRAY));
            Component hover = Component.text(cmd.run() ? "Click to run" : "Click to put it in your chat box", NamedTextColor.YELLOW);
            sender.sendMessage(line.hoverEvent(HoverEvent.showText(hover))
                    .clickEvent(cmd.run() ? ClickEvent.runCommand(cmd.fill()) : ClickEvent.suggestCommand(cmd.fill())));
        }

        if (pages.size() > 1) {
            Component prev = page > 1
                    ? Component.text("[< " + title(pages.get(page - 2)) + "]", NamedTextColor.AQUA)
                            .hoverEvent(HoverEvent.showText(Component.text("Go to page " + (page - 1))))
                            .clickEvent(ClickEvent.runCommand("/giveaway help " + (page - 1)))
                    : Component.text("[<]", NamedTextColor.DARK_GRAY);
            Component next = page < pages.size()
                    ? Component.text("[" + title(pages.get(page)) + " >]", NamedTextColor.AQUA)
                            .hoverEvent(HoverEvent.showText(Component.text("Go to page " + (page + 1))))
                            .clickEvent(ClickEvent.runCommand("/giveaway help " + (page + 1)))
                    : Component.text("[>]", NamedTextColor.DARK_GRAY);
            sender.sendMessage(prev.append(Component.text("   page " + page + "/" + pages.size() + "   ", NamedTextColor.GRAY)).append(next));
        }
    }
}
