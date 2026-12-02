package dev.simplegiveaway;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.potion.PotionEffectType;

/**
 * Insurance: the wheel's elder guardian has no AI, so it should never curse anyone, but if the
 * mining fatigue curse is ever applied while a wheel is up, it is cancelled.
 */
public final class CurseGuard implements Listener {
    private final SimpleGiveawayPlugin plugin;

    public CurseGuard(SimpleGiveawayPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onEffect(EntityPotionEffectEvent event) {
        if (!plugin.wheelActive()) {
            return;
        }
        if (event.getCause() == EntityPotionEffectEvent.Cause.ATTACK
                && PotionEffectType.MINING_FATIGUE.equals(event.getModifiedType())) {
            event.setCancelled(true);
        }
    }
}
