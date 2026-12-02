package dev.simplegiveaway;

import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.EntityType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * One entry of the "mobs:" section in config.yml: which mob floats in the middle of the wheel, how
 * big it is, and what it "shoots" at the heads. The attack is only particles and sounds, so it can
 * never hurt anyone or break anything.
 */
public record MobPreset(String key, EntityType type, double scale, boolean glow, Attack attack,
                        Particle particle, Particle impact, Color color, Color colorEnd,
                        int thickness, int interval, String sound, boolean baby, String glowColor,
                        String block, boolean rainbow) {

    private static String lastRandom = "";

    public enum Attack { BEAM, PROJECTILE, SONIC, LIGHTNING }

    /** Reads one preset; returns null (and logs) if the entry is missing or invalid. */
    public static MobPreset load(SimpleGiveawayPlugin plugin, FileConfiguration cfg, String rawKey) {
        String key = normalize(rawKey);
        ConfigurationSection s = cfg.getConfigurationSection("mobs." + key);
        if (s == null || !s.getBoolean("enabled", true)) {
            return null;
        }
        // "block: GOLD_BLOCK" shows a spinning block instead of a mob.
        String block = s.getString("block", "");
        EntityType type;
        if (block != null && !block.isBlank()) {
            Material material = Material.matchMaterial(block);
            if (material == null || !material.isItem()) {
                plugin.getLogger().warning("mobs." + key + ": unknown block '" + block + "'");
                return null;
            }
            block = material.name();
            type = EntityType.ARMOR_STAND;
        } else {
            block = "";
            try {
                type = EntityType.valueOf(String.valueOf(s.getString("type", "ELDER_GUARDIAN")).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("mobs." + key + ": unknown entity type '" + s.getString("type") + "'");
                return null;
            }
            if (!type.isSpawnable() || !type.isAlive()) {
                plugin.getLogger().warning("mobs." + key + ": " + type + " can't be used (must be a spawnable living mob)");
                return null;
            }
        }
        Attack attack;
        try {
            attack = Attack.valueOf(String.valueOf(s.getString("attack", "beam")).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            attack = Attack.BEAM;
        }
        Particle particle = particle(s.getString("particle", "END_ROD"), Particle.END_ROD);
        Particle impact = particle(s.getString("impact", s.getString("particle", "END_ROD")), particle);
        Color color = color(s.getString("color", "#FFFFFF"), Color.WHITE);
        Color colorEnd = color(s.getString("color-end", s.getString("color", "#FFFFFF")), color);
        String sound = s.getString("sound", "");
        return new MobPreset(key, type, Math.max(0.1, s.getDouble("scale", 1.0)), s.getBoolean("glow", true),
                attack, particle, impact, color, colorEnd,
                Math.max(1, Math.min(12, s.getInt("thickness", 1))),
                Math.max(4, s.getInt("interval", 12)), sound == null ? "" : sound, s.getBoolean("baby", false),
                String.valueOf(s.getString("glow-color", "random")),
                block, s.getBoolean("rainbow", false));
    }

    /** Keys of every enabled, valid mob in the config. */
    public static List<String> keys(SimpleGiveawayPlugin plugin, FileConfiguration cfg) {
        List<String> out = new ArrayList<>();
        ConfigurationSection root = cfg.getConfigurationSection("mobs");
        if (root != null) {
            for (String key : root.getKeys(false)) {
                if (load(plugin, cfg, key) != null) {
                    out.add(key);
                }
            }
        }
        return out;
    }

    /** Resolves wheel.mob: a mob key, "random", or "none". Falls back to elder_guardian. */
    public static MobPreset choose(SimpleGiveawayPlugin plugin, FileConfiguration cfg, String setting) {
        String key = setting == null || setting.isBlank() ? "elder_guardian" : normalize(setting);
        if (key.equals("none") || key.equals("off")) {
            return null;
        }
        if (key.equals("random")) {
            List<String> all = keys(plugin, cfg);
            if (all.size() > 1) {
                all.remove(lastRandom); // never the same mob twice in a row
            }
            if (!all.isEmpty()) {
                key = all.get(ThreadLocalRandom.current().nextInt(all.size()));
                lastRandom = key;
            }
        }
        MobPreset preset = load(plugin, cfg, key);
        return preset != null ? preset : load(plugin, cfg, "elder_guardian");
    }

    public static String normalize(String key) {
        return key == null ? "" : key.trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
    }

    private static Particle particle(String name, Particle fallback) {
        Particle p;
        try {
            p = Particle.valueOf(String.valueOf(name).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
        // Particles that need extra data (blocks, items, ...) are not supported here, except DUST (uses the color).
        if (p.getDataType() != Void.class && p != Particle.DUST) {
            return fallback;
        }
        return p;
    }

    private static Color color(String hex, Color fallback) {
        try {
            String h = hex.startsWith("#") ? hex.substring(1) : hex;
            return Color.fromRGB(Integer.parseInt(h, 16));
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
