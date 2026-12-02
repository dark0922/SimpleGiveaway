package dev.simplegiveaway;

import org.bukkit.Color;
import org.bukkit.Particle;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * A vertical ring of player heads floating in front of the host, with a spinning block (see CenterBlock) in the
 * middle. The winner is decided before the wheel is built; the animation only eases the ring to a
 * stop with that slot on top.
 *
 * While the wheel spins the middle block shoots beams at random heads (colored and effect particles,
 * all particles), slower as the wheel slows. Near the end (effects.beam-lock-progress) it locks
 * onto the winning head and keeps attacking it until the wheel finishes.
 *
 * Armor stands are used for the heads (rather than display entities) because they show up reliably
 * for Bedrock players.
 */
public final class Wheel {
    private final SimpleGiveawayPlugin plugin;
    private final World world;
    private final Location center;
    private final Vector right;
    private final float yaw;
    private final double radius;
    private final double headOffset;
    private final double headScale;
    private final int slots;
    private final int winnerSlot;
    private final List<ArmorStand> stands = new ArrayList<>();
    private final List<ArmorStand> extras = new ArrayList<>();
    private BukkitRunnable task;
    private double finalTheta;
    private boolean active;

    // The block in the middle and its beams (all cosmetic: particles and sounds only).
    private final CenterBlock preset;
    private final BeamStyles.Style beamStyle;
    private ArmorStand centerStand;
        private double appliedScale = 1.0;
    private boolean attacksOn;
    private int beamSlot = -1;
    private int beamAge;
    private boolean locked;
    private Supplier<Collection<Player>> audienceRef = List::of;
    private boolean soundsOn;

    public Wheel(SimpleGiveawayPlugin plugin, Location origin, int slots, int winnerSlot, CenterBlock preset,
                 BeamStyles.Style beamStyle) {
        this.plugin = plugin;
        this.preset = preset;
        this.beamStyle = beamStyle;
        this.world = origin.getWorld();
        this.slots = slots;
        this.winnerSlot = winnerSlot;
        this.radius = plugin.getConfig().getDouble("wheel.radius", 2.2);
        // Heads are sized from the gap between neighbours (wheel.head-size = share of that gap), so they stay
        // nicely big whatever the radius or head count. The stand's model scales, so offsets scale with it.
        double spacing = 2 * Math.PI * radius / slots;
        double fill = plugin.getConfig().getDouble("wheel.head-size", 0.55);
        this.headScale = Math.max(0.6, Math.min(3.0, spacing * fill / 0.625));
        this.headOffset = plugin.getConfig().getDouble("wheel.head-offset", 1.72) * headScale;
        double distance = plugin.getConfig().getDouble("wheel.distance", 5.0);

        Vector dir = origin.getDirection().setY(0);
        if (dir.lengthSquared() < 1.0E-6) {
            dir = new Vector(0, 0, 1);
        }
        dir.normalize();

        this.center = origin.clone().add(dir.clone().multiply(distance));
        double lift = plugin.getConfig().getDouble("wheel.height", 3.0);
        this.center.setY(origin.getY() + radius + 0.6 + lift);
        this.right = new Vector(-dir.getZ(), 0, dir.getX());
        Location facing = center.clone();
        facing.setDirection(dir.clone().multiply(-1)); // heads and block face the host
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

    /** The visual center of a head (the stand's feet are headOffset below it). */
    private Location headCenter(int slot, double theta) {
        Location loc = position(slot, theta);
        loc.setY(loc.getY() + headOffset);
        return loc;
    }

    private ArmorStand spawnStand(Location loc, ItemStack helmet) {
        return world.spawn(loc, ArmorStand.class, stand -> {
            AttributeInstance sc = stand.getAttribute(Attribute.SCALE);
            if (sc != null) {
                sc.setBaseValue(headScale);
            }
            stand.setInvisible(true);
            stand.setGravity(false);
            stand.setMarker(true);
            stand.setInvulnerable(true);
            stand.setSilent(true);
            stand.setPersistent(false);
            stand.setBasePlate(false);
            stand.setArms(false);
            stand.addScoreboardTag(SimpleGiveawayPlugin.WHEEL_TAG);
            if (helmet != null && stand.getEquipment() != null) {
                stand.getEquipment().setHelmet(helmet);
            }
        });
    }

    public void spawn(List<ItemStack> heads) {
        active = true;
        plugin.wheelStarted();

        for (int i = 0; i < slots; i++) {
            stands.add(spawnStand(position(i, 0), heads.get(i)));
        }
        String pointerName = plugin.getConfig().getString("wheel.pointer", "GOLD_BLOCK");
        Material pointer = pointerName == null || pointerName.isBlank() ? null : Material.matchMaterial(pointerName);
        if (pointer != null && pointer.isItem()) {
            Location loc = center.clone().add(0, radius + 0.35 + 0.6 * headScale, 0);
            loc.setY(loc.getY() - headOffset);
            loc.setYaw(yaw);
            extras.add(spawnStand(loc, new ItemStack(pointer)));
        }

        if (preset != null) {
            spawnBlock();
        }
    }

    /** The spinning block (e.g. gold block) in the middle of the wheel. */
    private void spawnBlock() {
        Material material = Material.matchMaterial(preset.block());
        double size = radius * plugin.getConfig().getDouble("wheel.center-size", 0.45) * preset.scale();
        double scale = Math.max(0.3, Math.min(6.0, size / 0.625)); // a block helmet is 0.625 blocks wide
        appliedScale = scale;
        Location loc = center.clone();
        loc.setY(loc.getY() - 1.72 * scale);
        loc.setYaw(yaw);
        ArmorStand stand = world.spawn(loc, ArmorStand.class, a -> {
            a.setInvisible(true);
            a.setGravity(false);
            a.setMarker(true);
            a.setInvulnerable(true);
            a.setSilent(true);
            a.setPersistent(false);
            a.setBasePlate(false);
            a.setArms(false);
            a.addScoreboardTag(SimpleGiveawayPlugin.WHEEL_TAG);
            AttributeInstance sc = a.getAttribute(Attribute.SCALE);
            if (sc != null) {
                sc.setBaseValue(scale);
            }
            if (material != null && a.getEquipment() != null) {
                a.getEquipment().setHelmet(new ItemStack(material));
            }
        });
        centerStand = stand;
        attacksOn = plugin.getConfig().getDouble("effects.beam-seconds", 2.0) > 0;
    }

    /** One-line summary of the middle block and beam that were used (shown to /giveaway test and written to the console). */
    public String describeCenter() {
        String heads = "heads x" + String.format("%.2f", headScale);
        if (preset == null) {
            return heads + ", no middle block";
        }
        String beamName = beamStyle != null && preset.attack() == CenterBlock.Attack.BEAM ? ", beam " + beamStyle.name() : "";
        return heads + ", block " + preset.key() + beamName + " (" + preset.attack().name().toLowerCase() + ", scale "
                + String.format("%.2f", appliedScale) + ")";
    }

    public void spin(int totalTicks, Supplier<Collection<Player>> audience, boolean sounds, Runnable onLanded) {
        this.audienceRef = audience;
        this.soundsOn = sounds;
        double twoPi = 2 * Math.PI;
        double landing = ((-twoPi * winnerSlot / slots) % twoPi + twoPi) % twoPi;
        this.finalTheta = twoPi * 4 + landing; // four full turns, then settle with the winner on top
        final double target = this.finalTheta;
        final double lockAt = Math.max(0.3, Math.min(0.95,
                plugin.getConfig().getDouble("effects.beam-lock-progress", 0.8)));

        task = new BukkitRunnable() {
            int ticks = 0;
            int lastSegment = 0;
            int nextHop = 10;

            @Override
            public void run() {
                ticks++;
                double progress = Math.min(1.0, ticks / (double) totalTicks);
                double eased = 1 - Math.pow(1 - progress, 3);
                double theta = target * eased;

                for (int i = 0; i < stands.size(); i++) {
                    stands.get(i).teleport(position(i, theta));
                }

                if (centerStand != null && centerStand.isValid()) {
                    centerStand.setRotation(yaw + ticks * 6f, 0f); // the block spins slowly
                }

                // The beams: random hops between heads, then lock onto the winner.
                if (attacksOn && centerStand != null && centerStand.isValid()) {
                    if (!locked && progress >= lockAt) {
                        lockOn(theta);
                    } else if (!locked && ticks >= nextHop) {
                        ThreadLocalRandom random = ThreadLocalRandom.current();
                        int slot;
                        do {
                            slot = random.nextInt(slots);
                        } while (slot == beamSlot && slots > 1);
                        hop(slot, theta);
                        // Hops slow down as the wheel slows: roughly 8 ticks apart at first, 30+ near the end.
                        nextHop = ticks + 8 + (int) (progress * 24) + random.nextInt(0, 5);
                    }
                    tickAttack(theta);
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

    private void playSound(float volume, float pitch) {
        if (!soundsOn || preset == null || preset.sound().isEmpty()) {
            return;
        }
        for (Player p : audienceRef.get()) {
            p.playSound(p.getLocation(), preset.sound(), SoundCategory.MASTER, volume, pitch);
        }
    }

    /** The middle block picks a new head: the beam jumps to it. */
    private void hop(int slot, double theta) {
        beamSlot = slot;
        beamAge = 0;
        playSound(0.35f, 1.1f);
    }

    /** The beam commits to the winning head. */
    private void lockOn(double theta) {
        locked = true;
        beamSlot = winnerSlot;
        beamAge = 0;
        playSound(1f, 0.8f);
    }

    /** Runs every tick while beaming (during the spin and the hold after it lands). */
    private void tickAttack(double theta) {
        if (beamSlot < 0) {
            return;
        }
        Location head = headCenter(beamSlot, theta);
        if (beamStyle != null) {
            drawStyledBeam(head);
        } else {
            drawBeam(head);
        }
        beamAge++;
    }

    private void emit(Particle particle, Location loc, int count, double spread, float dustSize, Color color) {
        Object data = particle == Particle.DUST ? new Particle.DustOptions(color, dustSize) : null;
        world.spawnParticle(particle, loc, count, spread, spread, spread, 0, data, true);
    }

    /** Continuous line from the middle block to the head; shifts from color to color-end like a charging beam. */
    private void drawBeam(Location to) {
        Location from = center.clone();
        Vector line = to.toVector().subtract(from.toVector());
        double length = line.length();
        if (length < 0.5) {
            return;
        }
        Vector step = line.clone().normalize().multiply(0.3);
        double charge = Math.min(1.0, beamAge / 30.0);
        Color a = preset.color();
        Color b = preset.colorEnd();
        Color color = Color.fromRGB(
                (int) (a.getRed() + (b.getRed() - a.getRed()) * charge),
                (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * charge),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * charge));
        Location point = from.clone().add(step.clone().multiply(1.5)); // start just outside the block
        int count = (int) (length / 0.3) - 1;
        for (int i = 0; i < count; i++) {
            Color pointColor = color;
            if (preset.rainbow()) {
                // colors flow along the beam and change over time
                pointColor = hsv(((i * 0.035 + beamAge * 0.04) % 1.0 + 1.0) % 1.0);
            }
            emit(preset.particle(), point, preset.thickness(), preset.thickness() > 1 ? 0.08 : 0, 1.5f, pointColor);
            point.add(step);
        }
    }

    /** Draws the chosen BeamStyles look from the middle of the wheel to the head. */
    private void drawStyledBeam(Location to) {
        Location from = center.clone();
        Vector line = to.toVector().subtract(from.toVector());
        double length = line.length();
        if (length < 0.5) {
            return;
        }
        BeamStyles.Style st = beamStyle;
        Vector dir = line.clone().normalize();
        // two vectors perpendicular to the beam, for spirals
        Vector ref = Math.abs(dir.getY()) > 0.95 ? new Vector(1, 0, 0) : new Vector(0, 1, 0);
        Vector u = dir.clone().crossProduct(ref).normalize();
        Vector v = dir.clone().crossProduct(u).normalize();

        double stepLen = st.mode() == BeamStyles.Mode.JAGGED ? 0.5 : (st.mode() == BeamStyles.Mode.FAN ? 0.45 : 0.3);
        int count = (int) (length / stepLen) - 1;
        Location base = from.clone().add(dir.clone().multiply(1.2));
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double charge = Math.min(1.0, beamAge / 30.0);

        for (int i = 0; i < count; i++) {
            double along = i * stepLen;
            double frac = count <= 1 ? 0 : i / (double) (count - 1);
            Location point = base.clone().add(dir.clone().multiply(along));
            switch (st.mode()) {
                case FADE -> emit(Particle.DUST, point, 1, 0, 1.5f, lerp(st.a(), st.b(), frac));
                case CHARGE -> emit(Particle.DUST, point, 1, 0, 1.5f, lerp(st.a(), st.b(), charge));
                case PULSE -> {
                    long band = (long) Math.floor((along - beamAge * 0.45) / 1.2);
                    emit(Particle.DUST, point, 1, 0, 1.6f, (band & 1L) == 0 ? st.a() : st.b());
                }
                case RAINBOW -> emit(Particle.DUST, point, 1, 0, 1.5f, hsv(wrap(i * 0.035 + beamAge * 0.04)));
                case HELIX, RAINBOW_HELIX -> {
                    double angle = i * 0.45 + beamAge * 0.35;
                    double r = 0.45;
                    Vector off1 = u.clone().multiply(Math.cos(angle) * r).add(v.clone().multiply(Math.sin(angle) * r));
                    Color c1 = st.mode() == BeamStyles.Mode.HELIX ? st.a() : hsv(wrap(i * 0.035 + beamAge * 0.04));
                    Color c2 = st.mode() == BeamStyles.Mode.HELIX ? st.b() : hsv(wrap(i * 0.035 + beamAge * 0.04 + 0.5));
                    emit(Particle.DUST, point.clone().add(off1), 1, 0, 1.3f, c1);
                    emit(Particle.DUST, point.clone().subtract(off1), 1, 0, 1.3f, c2);
                    if ((i & 1) == 0) { // thin core so the beam reads as one object
                        emit(Particle.DUST, point, 1, 0, 0.9f, lerp(c1, c2, 0.5));
                    }
                }
                case SOLO -> emit(st.solo(), point, st.soloThickness(), st.soloThickness() > 1 ? 0.1 : 0, 1.5f, Color.WHITE);
                case FAN -> {
                    // flat ribbon across the beam whose width flutters along its length
                    double w = 0.2 + 0.5 * (0.5 + 0.5 * Math.sin(along * 0.5 - beamAge * 0.35));
                    for (int k = -2; k <= 2; k++) {
                        Location spot = point.clone().add(u.clone().multiply(k * w / 2.0));
                        if (st.solo() != null) {
                            emit(st.solo(), spot, st.soloThickness(), st.soloThickness() > 1 ? 0.05 * st.soloThickness() : 0,
                                    1.3f, Color.WHITE);
                        } else {
                            emit(Particle.DUST, spot, 1, 0, 1.3f, lerp(st.a(), st.b(), frac));
                        }
                    }
                }
                case WAVE -> {
                    double phase = along * 1.1 - beamAge * 0.5;
                    Vector off = u.clone().multiply(Math.sin(phase) * 0.45).add(v.clone().multiply(Math.cos(phase) * 0.15));
                    emit(Particle.DUST, point.clone().add(off), 1, 0, 1.4f, lerp(st.a(), st.b(), frac));
                    emit(Particle.DUST, point.clone().subtract(off), 1, 0, 1.4f, lerp(st.b(), st.a(), frac));
                }
                case TORNADO -> {
                    // three spiral strands that widen toward the head
                    double r = 0.1 + 0.75 * frac;
                    for (int strand = 0; strand < 3; strand++) {
                        double angle = i * 0.5 + beamAge * 0.3 + strand * 2.0944;
                        Vector off = u.clone().multiply(Math.cos(angle) * r).add(v.clone().multiply(Math.sin(angle) * r));
                        Color c = strand == 0 ? st.a() : strand == 1 ? st.b() : lerp(st.a(), st.b(), 0.5);
                        emit(Particle.DUST, point.clone().add(off), 1, 0, 1.3f, c);
                    }
                }
                case JAGGED -> {
                    Location jag = point.clone().add(random.nextDouble(-0.3, 0.3), random.nextDouble(-0.3, 0.3),
                            random.nextDouble(-0.3, 0.3));
                    emit(st.solo(), jag, st.soloThickness(), 0.05, 1.3f, Color.WHITE);
                }
            }
            if (st.accent() != null && random.nextDouble() < st.accentChance()) {
                emit(st.accent(), point.clone().add(random.nextDouble(-0.3, 0.3), random.nextDouble(-0.3, 0.3),
                        random.nextDouble(-0.3, 0.3)), 1, 0, 1.5f, Color.WHITE);
            }
        }
    }

    private static double wrap(double hue) {
        return ((hue % 1.0) + 1.0) % 1.0;
    }

    private static Color lerp(Color a, Color b, double t) {
        t = Math.max(0, Math.min(1, t));
        return Color.fromRGB(
                (int) (a.getRed() + (b.getRed() - a.getRed()) * t),
                (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    /** Fully saturated color for a hue between 0 and 1. */
    private static Color hsv(double hue) {
        double h = hue * 6.0;
        int sector = (int) Math.floor(h) % 6;
        double f = h - Math.floor(h);
        int up = (int) Math.round(255 * f);
        int down = 255 - up;
        return switch (sector) {
            case 0 -> Color.fromRGB(255, up, 0);
            case 1 -> Color.fromRGB(down, 255, 0);
            case 2 -> Color.fromRGB(0, 255, up);
            case 3 -> Color.fromRGB(0, down, 255);
            case 4 -> Color.fromRGB(up, 0, 255);
            default -> Color.fromRGB(255, 0, down);
        };
    }

    private void impactAt(Location loc) {
        emit(preset.impact(), loc, 20 + preset.thickness() * 3, 0.45, 2f, preset.color());
    }

    /**
     * The wheel has landed. The attack is already locked on the winning head; hold it there for the
     * given time (effects.beam-seconds), then run the callback. Without a middle block, or with a zero
     * duration, the callback runs right away.
     */
    public void beam(int ticks, boolean sounds, Supplier<Collection<Player>> audience, Runnable after) {
        if (!attacksOn || centerStand == null || !centerStand.isValid() || ticks <= 0) {
            stopAttack();
            after.run();
            return;
        }
        this.audienceRef = audience;
        this.soundsOn = sounds;
        if (!locked) {
            lockOn(finalTheta);
        }
        beamSlot = winnerSlot;

        new BukkitRunnable() {
            int left = ticks;

            @Override
            public void run() {
                if (left-- <= 0) {
                    cancel();
                    impactAt(headCenter(winnerSlot, finalTheta));
                    stopAttack();
                    after.run();
                    return;
                }
                tickAttack(finalTheta); // redraws the beam every tick while holding on the winner
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void stopAttack() {
        beamSlot = -1;
    }

    public void despawn() {
        if (task != null) {
            task.cancel();
        }
        stopAttack();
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
        if (centerStand != null && centerStand.isValid()) {
            centerStand.remove();
        }
        stands.clear();
        extras.clear();
        if (active) {
            active = false;
            plugin.wheelEnded();
        }
    }
}
