package dev.simplegiveaway;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.potion.PotionEffectType;

/**
 * Insurance: the cosmetic wheel pieces have no AI, so it should never curse anyone, but if the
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

    /** Wheel pieces can't be hurt by anything, including creative-mode players (who ignore plain invulnerability). */
    @EventHandler(ignoreCancelled = false)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity().getScoreboardTags().contains(SimpleGiveawayPlugin.WHEEL_TAG)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEntityEvent event) {
        if (event.getRightClicked().getScoreboardTags().contains(SimpleGiveawayPlugin.WHEEL_TAG)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteractAt(PlayerInteractAtEntityEvent event) {
        if (event.getRightClicked().getScoreboardTags().contains(SimpleGiveawayPlugin.WHEEL_TAG)) {
            event.setCancelled(true);
        }
    }
}
