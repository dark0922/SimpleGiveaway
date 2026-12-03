package dev.simplegiveaway;

import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.file.FileConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Keeps an old config.yml working after a plugin update, so the file never has to be deleted:
 *  1. Settings that are missing from the file are added with their default value.
 *  2. When the config format version goes up, the old file is backed up first, and any setting
 *     that still holds one of our OLD default values is moved to the new default. Values you
 *     changed to something else are never touched.
 *  3. Numeric settings that are far from the default are reported, so a stale value is easy to spot.
 */
public final class ConfigUpdater {
    /** Settings whose default changed in earlier versions: key -> the old default values. */
    private static final Map<String, List<Object>> OLD_DEFAULTS = Map.ofEntries(
            Map.entry("wheel.ring-size", List.of(12)),
            Map.entry("wheel.min-slots", List.of(8)),
            Map.entry("wheel.radius", List.of(2.2, 6.0, 7.5, 9.0)),
            Map.entry("wheel.distance", List.of(5.0, 11.0, 13.0, 16.0)),
            Map.entry("wheel.height", List.of(3.0)),
            Map.entry("settings.countdown-seconds", List.of(5)),
            Map.entry("settings.auto-close-minutes", List.of(2, 2.0)),
            Map.entry("effects.firework-count", List.of(5)),
            Map.entry("effects.lock-sound", List.of("entity.villager.trade")));

    /** Messages whose default text changed: key -> the old default texts. */
    private static final Map<String, List<String>> OLD_MESSAGES = Map.of(
            "messages.entered", List.of(
                    "<prefix><green>You entered the giveaway! (<count> entries)",
                    "<prefix><green>You entered the giveaway!"),
            "messages.hud-open", List.of(
                    "<aqua>Giveaway</aqua> <dark_gray>|</dark_gray> <gray>Entries:</gray> <gold><count></gold>"),
            "messages.hud-locked", List.of(
                    "<aqua>Giveaway</aqua> <dark_gray>|</dark_gray> <green>Entries Locked</green> <dark_gray>|</dark_gray> <gray>Entries:</gray> <gold><count></gold>"),
            "messages.win-title", List.of("<gold><bold><winner> won!"),
            "messages.win-subtitle", List.of("<yellow><prize>"),
            "messages.win-chat", List.of("<prefix><gold>Congrats <winner>! <winner> won <prize>!"),
            "messages.win-chat-noprize", List.of("<prefix><gold>Congrats <winner>! <winner> won!"),
            "messages.hud-closing", List.of(
                    "<aqua>Giveaway</aqua> <dark_gray>|</dark_gray> <yellow>Closing in <seconds></yellow> <dark_gray>|</dark_gray> <gray>Entries</gray> <gold><count></gold>"),
            "messages.closing", List.of("<prefix><yellow>Giveaway Entry Closing in <gold><seconds></gold>!"),
            "messages.test-started", List.of(
                    "<prefix><gray>Test giveaway with <count> fake entrants. It runs the exact same wheel as a real /gclose."));

    /** Numeric settings checked for "far from the default" (more than 50% off). */
    private static final List<String> WATCHED = List.of(
            "wheel.ring-size", "wheel.min-slots", "wheel.radius", "wheel.distance", "wheel.height",
            "wheel.center-size", "wheel.head-size", "settings.spin-seconds", "effects.beam-seconds");

    /** Runs the update and returns human-readable notes (also logged to the console). */
    public static List<String> run(SimpleGiveawayPlugin plugin) {
        List<String> notes = new ArrayList<>();
        FileConfiguration cfg = plugin.getConfig();
        Configuration defaults = cfg.getDefaults();
        if (defaults == null) {
            return notes;
        }
        boolean changed = false;

        int current = defaults.getInt("config-version", 1);
        int saved = cfg.contains("config-version", true) ? cfg.getInt("config-version") : 0;
        if (saved < current) {
            backup(plugin, notes);
            for (Map.Entry<String, List<Object>> e : OLD_DEFAULTS.entrySet()) {
                String key = e.getKey();
                if (!cfg.contains(key, true)) {
                    continue;
                }
                Object value = cfg.get(key);
                for (Object old : e.getValue()) {
                    if (same(value, old)) {
                        cfg.set(key, defaults.get(key));
                        notes.add("Updated " + key + ": " + value + " -> " + defaults.get(key) + " (new default)");
                        changed = true;
                        break;
                    }
                }
            }
            for (Map.Entry<String, List<String>> e : OLD_MESSAGES.entrySet()) {
                String currentText = cfg.getString(e.getKey());
                if (currentText != null && e.getValue().contains(currentText) && defaults.isSet(e.getKey())) {
                    cfg.set(e.getKey(), defaults.get(e.getKey()));
                    notes.add("Updated " + e.getKey() + " to the new wording");
                }
            }
            if (saved < 4) {
                // Old layout: wheel.mob / wheel.mob-size / mobs: / mob-* messages. Move to the new names.
                String oldChoice = cfg.contains("wheel.mob", true) ? cfg.getString("wheel.mob") : null;
                var blocks = defaults.getConfigurationSection("center-blocks");
                String choice = "random";
                if (oldChoice != null && blocks != null
                        && (oldChoice.equals("none") || blocks.contains(oldChoice))) {
                    choice = oldChoice; // e.g. gold_block, diamond_block, none
                }
                cfg.set("wheel.center-block", choice);
                if (cfg.contains("wheel.mob-size", true) && !cfg.contains("wheel.center-size", true)) {
                    cfg.set("wheel.center-size", cfg.getDouble("wheel.mob-size"));
                }
                for (String old : List.of("wheel.mob", "wheel.mob-size", "mobs", "messages.mob-list",
                        "messages.mob-unknown", "messages.mob-set")) {
                    if (cfg.contains(old, true)) {
                        cfg.set(old, null);
                    }
                }
                notes.add("Renamed the old mob settings to center-block / center-size / center-blocks "
                        + "(all old mob entries removed; middle block is '" + choice + "')");
            }
            cfg.set("config-version", current);
            changed = true;
        }

        int added = 0;
        for (String key : defaults.getKeys(true)) {
            if (!defaults.isConfigurationSection(key) && !cfg.contains(key, true)) {
                added++;
            }
        }
        if (added > 0) {
            notes.add("Added " + added + " missing setting(s) from the defaults");
            changed = true;
        }
        if (changed) {
            cfg.options().copyDefaults(true);
            plugin.saveConfig();
            plugin.reloadConfig(); // load the saved file so the new settings are active right now, not after the next restart
        }

        notes.addAll(warnings(plugin));
        for (String note : notes) {
            plugin.getLogger().info("[config] " + note);
        }
        return notes;
    }

    /** Warnings for numeric settings that are far from the default. */
    public static List<String> warnings(SimpleGiveawayPlugin plugin) {
        List<String> out = new ArrayList<>();
        FileConfiguration cfg = plugin.getConfig();
        Configuration defaults = cfg.getDefaults();
        if (defaults == null) {
            return out;
        }
        for (String key : WATCHED) {
            if (!cfg.contains(key, true) || !defaults.isSet(key)) {
                continue;
            }
            double value = cfg.getDouble(key);
            double def = defaults.getDouble(key);
            if (def != 0 && Math.abs(value - def) / Math.abs(def) > 0.5) {
                out.add("Warning: " + key + " is " + trim(value) + " but the default is " + trim(def)
                        + " (fine if intended; delete the line to use the default)");
            }
        }
        return out;
    }

    private static void backup(SimpleGiveawayPlugin plugin, List<String> notes) {
        Path file = plugin.getDataFolder().toPath().resolve("config.yml");
        if (!Files.exists(file)) {
            return;
        }
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"));
        Path copy = plugin.getDataFolder().toPath().resolve("config-backup-" + stamp + ".yml");
        try {
            Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
            notes.add("Backed up your old config to " + copy.getFileName());
        } catch (IOException e) {
            plugin.getLogger().warning("Could not back up config.yml: " + e.getMessage());
        }
    }

    private static boolean same(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) {
            return Double.compare(x.doubleValue(), y.doubleValue()) == 0;
        }
        return a != null && a.equals(b);
    }

    private static String trim(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    private ConfigUpdater() { }
}
