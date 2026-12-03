package dev.simplegiveaway;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class SimpleGiveawayPlugin extends JavaPlugin {
    public static final String WHEEL_TAG = "simplegiveaway_wheel";

    private GiveawayManager manager;
    private Msg msg;
    private NamespacedKey fireworkKey;
    private int activeWheels;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        ConfigUpdater.run(this);
        msg = new Msg(this);
        fireworkKey = new NamespacedKey(this, "firework");
        manager = new GiveawayManager(this);
        removeLeftoverWheels();
        getLogger().info("SimpleGiveaway " + getPluginMeta().getVersion() + " loaded. Middle block: "
                + getConfig().getString("wheel.center-block", "random") + ". Available blocks: "
                + String.join(", ", CenterBlock.keys(this, getConfig())));

        GiveawayCommand handler = new GiveawayCommand(this);
        for (String name : List.of("giveaway", "gstart", "genter", "gwithdraw", "gstatus", "gclose", "gcancel", "gremove", "gtest")) {
            PluginCommand command = getCommand(name);
            if (command != null) {
                command.setExecutor(handler);
                command.setTabCompleter(handler);
            }
        }
        Bukkit.getPluginManager().registerEvents(new FireworkListener(fireworkKey), this);
        Bukkit.getPluginManager().registerEvents(new CurseGuard(this), this);
        Bukkit.getPluginManager().registerEvents(new HostListener(this), this);
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.shutdown();
        }
        removeLeftoverWheels();
    }

    /** Wheel stands are non-persistent, but this also clears any left in loaded chunks. */
    private void removeLeftoverWheels() {
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (entity.getScoreboardTags().contains(WHEEL_TAG)) {
                    entity.remove();
                } else if (entity instanceof org.bukkit.entity.ElderGuardian guardian
                        && !guardian.hasAI() && guardian.isInvulnerable() && guardian.isSilent()) {
                    guardian.remove(); // a leftover cosmetic elder guardian from an older version of this plugin
                }
            }
        }
    }

    public void wheelStarted() {
        activeWheels++;
    }

    public void wheelEnded() {
        activeWheels = Math.max(0, activeWheels - 1);
    }

    public boolean wheelActive() {
        return activeWheels > 0;
    }

    public GiveawayManager manager() {
        return manager;
    }

    public Msg msg() {
        return msg;
    }

    public NamespacedKey fireworkKey() {
        return fireworkKey;
    }
}
