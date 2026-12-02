package dev.simplegiveaway;

import org.bukkit.Color;
import org.bukkit.Particle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Library of beam looks. Colored beams come from curated palettes (each paired with an accent
 * effect that suits it), shown in several motions; there are also solo effect beams (lightning,
 * sakura storm, ender stream, ...) and hand-made combinations. Everything is particles only.
 */
public final class BeamStyles {
    public enum Mode { FADE, CHARGE, PULSE, HELIX, RAINBOW, RAINBOW_HELIX, SOLO, JAGGED, FAN, WAVE, TORNADO }

    /**
     * mode: how the colors move along the beam. a/b: the two colors. accent: optional effect particle
     * sprinkled along the beam (accentChance per point). solo: the particle the whole beam is made of
     * (SOLO and JAGGED modes).
     */
    public record Style(String name, Mode mode, Color a, Color b, Particle accent, double accentChance,
                        Particle solo, int soloThickness) { }

    private static final Map<String, Style> STYLES = new LinkedHashMap<>();
    private static String last = "";

    private static Particle particle(String name) {
        try {
            Particle p = Particle.valueOf(name);
            return p.getDataType() == Void.class ? p : null; // skip anything that needs extra data
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Color hex(String h) {
        return Color.fromRGB(Integer.parseInt(h.substring(1), 16));
    }

    private static void add(Style s) {
        STYLES.putIfAbsent(s.name(), s);
    }

    static {
        // name, color A, color B, accent particle that suits the palette
        String[][] palettes = {
                {"ice", "#9FE8FF", "#FFFFFF", "SNOWFLAKE"},
                {"frost", "#E0F7FF", "#7FB2FF", "SNOWFLAKE"},
                {"fire", "#FF3B00", "#FFD000", "FLAME"},
                {"lava", "#FF5A00", "#8A0F00", "LAVA"},
                {"soul", "#3FE0E0", "#7B3FE4", "SOUL_FIRE_FLAME"},
                {"toxic", "#7CFF00", "#1A8F2E", "HAPPY_VILLAGER"},
                {"ocean", "#00C2FF", "#0047FF", "BUBBLE"},
                {"sunset", "#FF5E3A", "#FFCF40", "GLOW"},
                {"royal", "#7A3CFF", "#FFD700", "ENCHANT"},
                {"candy", "#FF7BD0", "#7BD8FF", "HEART"},
                {"emerald", "#00E676", "#B9FFD9", "HAPPY_VILLAGER"},
                {"ruby", "#FF1744", "#FF8A80", "CRIMSON_SPORE"},
                {"gold", "#FFD700", "#FFF2A0", "WAX_ON"},
                {"void", "#8A2BE2", "#2B0A4E", "PORTAL"},
                {"cherry", "#FFB7C5", "#FF6FA3", "CHERRY_LEAVES"},
                {"mint", "#98FFD1", "#00BFA5", "END_ROD"},
                {"aurora", "#00FF9D", "#7A5CFF", "GLOW"},
                {"neon", "#FF00E5", "#00F0FF", "ELECTRIC_SPARK"},
                {"bloodmoon", "#8B0000", "#FF4D4D", "CRIMSON_SPORE"},
                {"electric", "#FFF700", "#3CA8FF", "ELECTRIC_SPARK"},
                {"copper", "#B87333", "#FFB074", "WAX_ON"},
                {"plasma", "#FF2DF5", "#6A2DFF", "END_ROD"},
        };
        Object[][] modes = {{"fade", Mode.FADE}, {"charge", Mode.CHARGE}, {"pulse", Mode.PULSE}, {"helix", Mode.HELIX},
                {"blade", Mode.FAN}, {"wave", Mode.WAVE}, {"tornado", Mode.TORNADO}};
        for (String[] pal : palettes) {
            Color a = hex(pal[1]);
            Color b = hex(pal[2]);
            Particle accent = particle(pal[3]);
            for (Object[] m : modes) {
                String base = pal[0] + "_" + m[0];
                add(new Style(base, (Mode) m[1], a, b, null, 0, null, 0));
                if (accent != null) {
                    add(new Style(base + "_" + accent.name().toLowerCase(Locale.ROOT), (Mode) m[1], a, b,
                            accent, 0.12, null, 0));
                }
            }
        }

        // Solo effect beams: the whole beam is one particle type.
        Object[][] solos = {
                {"lightning", "ELECTRIC_SPARK", 2, true},
                {"sakura_storm", "CHERRY_LEAVES", 2, false},
                {"snowfall", "SNOWFLAKE", 2, false},
                {"enchant_stream", "ENCHANT", 3, false},
                {"ender_stream", "PORTAL", 4, false},
                {"soul_fire", "SOUL_FIRE_FLAME", 1, false},
                {"flame_stream", "FLAME", 1, false},
                {"heart_beam", "HEART", 1, false},
                {"firework_spark", "FIREWORK", 1, false},
                {"end_rod_laser", "END_ROD", 1, false},
                {"glow_stream", "GLOW", 2, false},
                {"happy_stream", "HAPPY_VILLAGER", 1, false},
                {"wax_gold", "WAX_ON", 2, false},
                {"wax_frost", "WAX_OFF", 2, false},
        };
        for (Object[] s : solos) {
            Particle p = particle((String) s[1]);
            if (p != null) {
                add(new Style((String) s[0], (Boolean) s[3] ? Mode.JAGGED : Mode.SOLO, Color.WHITE, Color.WHITE,
                        null, 0, p, (Integer) s[2]));
            }
        }

        // Fan / blade beams: a flat ribbon of particles that flutters along the beam (the portal blade look).
        Object[][] fans = {
                {"ender_fan", "PORTAL", 5, null, 0.0},
                {"ender_blade", "PORTAL", 3, null, 0.0},
                {"ender_storm", "PORTAL", 8, null, 0.0},
                {"ender_fan_sparkle", "PORTAL", 5, "END_ROD", 0.15},
                {"ender_fan_soul", "PORTAL", 5, "SOUL_FIRE_FLAME", 0.12},
                {"ender_fan_ember", "PORTAL", 5, "FLAME", 0.12},
                {"ender_blade_enchant", "PORTAL", 4, "ENCHANT", 0.2},
                {"ender_storm_lightning", "PORTAL", 6, "ELECTRIC_SPARK", 0.3},
                {"reverse_portal_fan", "REVERSE_PORTAL", 5, null, 0.0},
                {"nautilus_fan", "NAUTILUS", 4, null, 0.0},
                {"enchant_fan", "ENCHANT", 4, null, 0.0},
                {"end_rod_blade", "END_ROD", 1, null, 0.0},
                {"soul_fan", "SOUL_FIRE_FLAME", 1, null, 0.0},
                {"flame_blade", "FLAME", 1, null, 0.0},
                {"snow_fan", "SNOWFLAKE", 2, null, 0.0},
                {"cherry_fan", "CHERRY_LEAVES", 2, null, 0.0},
                {"electric_fan", "ELECTRIC_SPARK", 2, null, 0.0},
                {"glow_fan", "GLOW", 2, null, 0.0},
                {"firework_fan", "FIREWORK", 1, null, 0.0},
                {"wax_fan", "WAX_ON", 2, null, 0.0},
        };
        for (Object[] f : fans) {
            Particle p = particle((String) f[1]);
            if (p != null) {
                Particle accent = f[3] == null ? null : particle((String) f[3]);
                add(new Style((String) f[0], Mode.FAN, Color.WHITE, Color.WHITE, accent,
                        accent == null ? 0 : (Double) f[4], p, (Integer) f[2]));
            }
        }
        Particle portal = particle("PORTAL");
        if (portal != null) { // the original straight portal stream
            add(new Style("portal_classic", Mode.SOLO, Color.WHITE, Color.WHITE, null, 0, portal, 4));
        }

        // Hand-made combinations that look good together.
        Object[][] combos = {
                {"rainbow", Mode.RAINBOW, "#FFFFFF", "#FFFFFF", null, 0.0},
                {"rainbow_helix", Mode.RAINBOW_HELIX, "#FFFFFF", "#FFFFFF", null, 0.0},
                {"rainbow_sparkle", Mode.RAINBOW, "#FFFFFF", "#FFFFFF", "END_ROD", 0.2},
                {"rainbow_firework", Mode.RAINBOW_HELIX, "#FFFFFF", "#FFFFFF", "FIREWORK", 0.1},
                {"storm", Mode.FADE, "#FFF700", "#3CA8FF", "ELECTRIC_SPARK", 0.35},
                {"frozen_flame", Mode.HELIX, "#9FE8FF", "#FF7A1A", "SNOWFLAKE", 0.15},
                {"sakura_wind", Mode.FADE, "#FFB7C5", "#FFFFFF", "CHERRY_LEAVES", 0.22},
                {"royal_enchant", Mode.HELIX, "#7A3CFF", "#FFD700", "ENCHANT", 0.25},
                {"inferno", Mode.CHARGE, "#FFE600", "#FF1E00", "FLAME", 0.3},
                {"toxic_ender", Mode.PULSE, "#7CFF00", "#8A2BE2", "PORTAL", 0.3},
                {"angel", Mode.FADE, "#FFFFFF", "#FFD700", "END_ROD", 0.25},
                {"cursed_soul", Mode.HELIX, "#3FE0E0", "#8A2BE2", "SOUL_FIRE_FLAME", 0.2},
                {"candy_hearts", Mode.PULSE, "#FF7BD0", "#7BD8FF", "HEART", 0.07},
                {"deep_sea", Mode.FADE, "#00E5FF", "#001F7A", "BUBBLE", 0.15},
                {"ruby_gold", Mode.HELIX, "#FF1744", "#FFD700", "WAX_ON", 0.15},
                {"emerald_gold", Mode.PULSE, "#00E676", "#FFD700", "HAPPY_VILLAGER", 0.12},
                {"guardian", Mode.CHARGE, "#5CE6E6", "#FF4A3A", null, 0.0},
        };
        for (Object[] c : combos) {
            Particle accent = c[4] == null ? null : particle((String) c[4]);
            add(new Style((String) c[0], (Mode) c[1], hex((String) c[2]), hex((String) c[3]), accent,
                    accent == null ? 0 : (Double) c[5], null, 0));
        }
    }

    public static List<String> names() {
        return new ArrayList<>(STYLES.keySet());
    }

    public static int count() {
        return STYLES.size();
    }

    public static Style find(String name) {
        return STYLES.get(name == null ? "" : name.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_'));
    }

    /** "random" picks any style (never the same twice in a row); a name picks that style; "default" gives null. */
    public static Style choose(String setting) {
        if (setting != null && setting.equalsIgnoreCase("default")) {
            return null;
        }
        Style named = find(setting);
        if (named != null) {
            return named;
        }
        List<String> names = names();
        if (names.size() > 1) {
            names.remove(last);
        }
        String pick = names.get(ThreadLocalRandom.current().nextInt(names.size()));
        last = pick;
        return STYLES.get(pick);
    }

    private BeamStyles() { }
}
