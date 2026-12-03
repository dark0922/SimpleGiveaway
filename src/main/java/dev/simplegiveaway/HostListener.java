package dev.simplegiveaway;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/** Tells a host who was offline when their giveaway finished who won. */
public final class HostListener implements Listener {
    private final SimpleGiveawayPlugin plugin;

    public HostListener(SimpleGiveawayPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.manager().deliverMissedWinner(event.getPlayer());
    }
}
