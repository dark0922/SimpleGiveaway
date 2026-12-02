package dev.simplegiveaway;

import org.bukkit.Bukkit;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Detects Bedrock (Floodgate) players. Floodgate is optional: it is called by reflection so the
 * plugin still loads without it. Without Floodgate, UUID fallback detection is used.
 */
public final class Bedrock {
    private static boolean tried;
    private static Object api;
    private static Method isFloodgatePlayer;

    private Bedrock() {
    }

    public static boolean isBedrock(UUID uuid) {
        if (!tried) {
            tried = true;
            init();
        }
        if (api != null && isFloodgatePlayer != null) {
            try {
                return (boolean) isFloodgatePlayer.invoke(api, uuid);
            } catch (Exception ignored) {
                // fall through to the UUID check
            }
        }
        // Floodgate-generated UUIDs have a zero most-significant half.
        return uuid.getMostSignificantBits() == 0L;
    }

    private static void init() {
        if (Bukkit.getPluginManager().getPlugin("floodgate") == null) {
            return;
        }
        try {
            Class<?> clazz = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            api = clazz.getMethod("getInstance").invoke(null);
            isFloodgatePlayer = clazz.getMethod("isFloodgatePlayer", UUID.class);
        } catch (Throwable t) {
            api = null;
            isFloodgatePlayer = null;
        }
    }
}
