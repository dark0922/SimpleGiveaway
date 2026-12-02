package dev.simplegiveaway;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;

/**
 * A vertical ring of player heads floating in front of the host. The winner is decided before the
 * wheel is built; the animation only eases the ring to a stop with that slot under the pointer.
 * Armor stands are used (rather than display entities) because they show up reliably for Bedrock.
 */
public final class Wheel {
    private final SimpleGiveawayPlugin plugin;
    private final World world;
    private final Location center;
    private final Vector right;
    private final float yaw;
    private final double radius;
    private final double headOffset;
    private final int slots;
    private final int winnerSlot;
    private final List<ArmorStand> stands = new ArrayList<>();
    private final List<ArmorStand> extras = new ArrayList<>();
    private BukkitRunnable task;

    public Wheel(SimpleGiveawayPlugin plugin, Location origin, int slots, int winnerSlot) {
        this.plugin = plugin;
        this.world = origin.getWorld();
        this.slots = slots;
        this.winnerSlot = winnerSlot;
        this.radius = plugin.getConfig().getDouble("wheel.radius", 2.2);
        this.headOffset = plugin.getConfig().getDouble("wheel.head-offset", 1.72);
        double distance = plugin.getConfig().getDouble("wheel.distance", 5.0);

        Vector dir = origin.getDirection().setY(0);
        if (dir.lengthSquared() < 1.0E-6) {
            dir = new Vector(0, 0, 1);
        }
        dir.normalize();

        this.center = origin.clone().add(dir.clone().multiply(distance));
        this.center.setY(origin.getY() + radius + 0.6);
        this.right = new Vector(-dir.getZ(), 0, dir.getX());
        Location facing = center.clone();
        facing.setDirection(dir.clone().multiply(-1)); // heads face the host
        this.yaw = facing.getYaw();
    }

    public Location center() {
        return center.clone();
    }

    /** Slot 0 is the top of the ring; angles increase clockwise as seen from the host. */
    private Location position(int slot, double theta) {
        double angle = 2 * Math.PI * slot / slots + theta;
        Vector offset = right.clone().multiply(radius * Math.sin(angle))
                .add(new Vector(0, radius * Math.cos(angle), 0));
        Location loc = center.clone().add(offset);
        loc.setY(loc.getY() - headOffset);
        loc.setYaw(yaw);
        loc.setPitch(0f);
        return loc;
    }

    private ArmorStand spawnStand(Location loc, ItemStack helmet) {
        return world.spawn(loc, ArmorStand.class, stand -> {
            stand.setInvisible(true);
            stand.setGravity(false);
            stand.setMarker(true);
            stand.setInvulnerable(true);
            stand.setSilent(true);
            stand.setPersistent(false);
            stand.setBasePlate(false);
            stand.setArms(false);
            stand.addScoreboardTag(SimpleGiveawayPlugin.WHEEL_TAG);
            if (stand.getEquipment() != null) {
                stand.getEquipment().setHelmet(helmet);
            }
        });
    }

    public void spawn(List<ItemStack> heads) {
        for (int i = 0; i < slots; i++) {
            stands.add(spawnStand(position(i, 0), heads.get(i)));
        }
        String pointerName = plugin.getConfig().getString("wheel.pointer", "GOLD_BLOCK");
        Material pointer = pointerName == null || pointerName.isBlank() ? null : Material.matchMaterial(pointerName);
        if (pointer != null && pointer.isItem()) {
            Location loc = center.clone().add(0, radius + 0.95, 0);
            loc.setY(loc.getY() - headOffset);
            loc.setYaw(yaw);
            extras.add(spawnStand(loc, new ItemStack(pointer)));
        }
    }

    public void spin(int totalTicks, Supplier<Collection<Player>> audience, boolean sounds, Runnable onLanded) {
        double twoPi = 2 * Math.PI;
        double landing = ((-twoPi * winnerSlot / slots) % twoPi + twoPi) % twoPi;
        double finalTheta = twoPi * 4 + landing; // four full turns, then settle with the winner on top

        task = new BukkitRunnable() {
            int ticks = 0;
            int lastSegment = 0;

            @Override
            public void run() {
                ticks++;
                double progress = Math.min(1.0, ticks / (double) totalTicks);
                double eased = 1 - Math.pow(1 - progress, 3);
                double theta = finalTheta * eased;

                for (int i = 0; i < stands.size(); i++) {
                    stands.get(i).teleport(position(i, theta));
                }

                int segment = (int) Math.floor(theta / (twoPi / slots));
                if (segment != lastSegment) {
                    lastSegment = segment;
                    if (sounds) {
                        float pitch = 0.7f + 0.8f * (float) progress;
                        for (Player p : audience.get()) {
                            p.playSound(p.getLocation(), "block.note_block.hat", SoundCategory.MASTER, 0.6f, pitch);
                        }
                    }
                }

                if (ticks >= totalTicks) {
                    cancel();
                    onLanded.run();
                }
            }
        };
        task.runTaskTimer(plugin, 1L, 1L);
    }

    public void despawn() {
        if (task != null) {
            task.cancel();
        }
        for (ArmorStand stand : stands) {
            if (stand.isValid()) {
                stand.remove();
            }
        }
        for (ArmorStand stand : extras) {
            if (stand.isValid()) {
                stand.remove();
            }
        }
        stands.clear();
        extras.clear();
    }
}
