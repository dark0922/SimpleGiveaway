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
 * A vertical ring of player heads floating in front of the host, with a mob (see MobPreset) in the
 * middle. The winner is decided before the wheel is built; the animation only eases the ring to a
 * stop with that slot on top.
 *
 * While the wheel spins the mob attacks random heads (beam, projectile, sonic boom or lightning,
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

    // The mob in the middle and its attack (all cosmetic: particles and sounds only).
    private final MobPreset preset;
    private final BeamStyles.Style beamStyle;
    private LivingEntity mob;
    private boolean mobFailed;
    private double appliedScale = 1.0;
    private Team glowTeam;
    private String glowEntry;
    private static final NamedTextColor[] GLOW_COLORS = {
            NamedTextColor.RED, NamedTextColor.GOLD, NamedTextColor.YELLOW, NamedTextColor.GREEN,
            NamedTextColor.AQUA, NamedTextColor.BLUE, NamedTextColor.LIGHT_PURPLE, NamedTextColor.WHITE,
            NamedTextColor.DARK_PURPLE, NamedTextColor.DARK_AQUA};
    private boolean attacksOn;
    private int beamSlot = -1;
    private int beamAge;
    private int flash;
    private int sinceFire;
    private boolean locked;
    private Supplier<Collection<Player>> audienceRef = List::of;
    private boolean soundsOn;
    private final List<Shot> shots = new ArrayList<>();

    private static final class Shot {
        final Location pos;
        final int slot;

        Shot(Location pos, int slot) {
            this.pos = pos;
            this.slot = slot;
        }
    }

    public Wheel(SimpleGiveawayPlugin plugin, Location origin, int slots, int winnerSlot, MobPreset preset,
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
        facing.setDirection(dir.clone().multiply(-1)); // heads and mob face the host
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

        if (preset != null && !preset.block().isEmpty()) {
            spawnBlock();
        } else if (preset != null) {
            Entity entity = null;
            try {
                entity = world.spawnEntity(center, preset.type());
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Could not spawn the wheel mob " + preset.type() + ": " + e.getMessage());
            }
            if (entity != null && entity.isValid() && entity instanceof LivingEntity living) {
                mob = living;
                living.setAI(false);           // cosmetic only: it never moves, attacks or curses anyone
                living.setGravity(false);
                living.setInvulnerable(true);  // cannot be hurt
                living.setSilent(true);
                living.setCollidable(false);
                living.setPersistent(false);
                living.setRemoveWhenFarAway(false);
                living.setGlowing(preset.glow());
                if (preset.glow()) {
                    applyGlowColor(living);
                }
                if (preset.baby() && living instanceof Ageable ageable) {
                    ageable.setBaby();
                    ageable.setAgeLock(true);
                }
                living.addScoreboardTag(SimpleGiveawayPlugin.WHEEL_TAG);
                AttributeInstance scale = living.getAttribute(Attribute.SCALE);
                if (scale != null) {
                    // Size relative to the wheel so the ratio always looks right: the mob's height becomes
                    // wheel.mob-size x radius (default 45%), times the mob's own "scale" multiplier.
                    scale.setBaseValue(1.0);
                    double natural = living.getBoundingBox().getHeight();
                    double fraction = plugin.getConfig().getDouble("wheel.mob-size", 0.45);
                    double wanted = natural > 0 ? radius * fraction * preset.scale() / natural : preset.scale();
                    // Never let a mob crowd the heads: at most 60% of the ring's diameter.
                    double widest = Math.max(1.0E-3, Math.max(natural, living.getBoundingBox().getWidthX()));
                    wanted = Math.min(wanted, radius * 1.2 / widest);
                    scale.setBaseValue(Math.max(0.05, wanted));
                    appliedScale = scale.getValue();
                }
                // Center it on the wheel by its (scaled) height, facing the host.
                Location loc = center.clone();
                loc.setY(loc.getY() - living.getBoundingBox().getHeight() / 2.0);
                loc.setYaw(yaw);
                loc.setPitch(0f);
                living.teleport(loc);
            } else {
                if (entity != null && entity.isValid()) {
                    entity.remove();
                }
                mobFailed = true;
                plugin.getLogger().warning("The wheel mob (" + preset.key() + ") did not spawn. Another plugin "
                        + "(for example region/WorldGuard mob-spawn protection) may be blocking mob spawns here.");
            }
            attacksOn = mob != null && plugin.getConfig().getDouble("effects.beam-seconds", 2.0) > 0;
        }
    }

    /** A spinning block (e.g. gold block) in the middle instead of a mob. */
    private void spawnBlock() {
        Material material = Material.matchMaterial(preset.block());
        double size = radius * plugin.getConfig().getDouble("wheel.mob-size", 0.45) * preset.scale();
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
        mob = stand;
        attacksOn = plugin.getConfig().getDouble("effects.beam-seconds", 2.0) > 0;
    }

    /** One-line summary of the mob that was used (shown to /giveaway test and written to the console). */
    public String describeMob() {
        String heads = "heads x" + String.format("%.2f", headScale);
        if (preset == null) {
            return heads + ", no mob";
        }
        if (mobFailed) {
            return heads + ", mob " + preset.key() + " FAILED to spawn (see console)";
        }
        String beamName = beamStyle != null && preset.attack() == MobPreset.Attack.BEAM ? ", beam " + beamStyle.name() : "";
        return heads + ", mob " + preset.key() + beamName + " (" + preset.attack().name().toLowerCase() + ", scale "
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

                if (mob instanceof ArmorStand block && mob.isValid()) {
                    block.setRotation(yaw + ticks * 6f, 0f); // the block spins slowly
                }

                // The mob's attack: random hops between heads, then lock onto the winner.
                if (attacksOn && mob != null && mob.isValid()) {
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

    /** Colors the glow outline by putting the mob on a scoreboard team of that color ("random" picks one each time). */
    private void applyGlowColor(LivingEntity living) {
        try {
            NamedTextColor color;
            String setting = preset.glowColor().toLowerCase(java.util.Locale.ROOT);
            if (setting.equals("none") || setting.equals("white")) {
                return; // default white glow
            } else if (setting.equals("random")) {
                color = GLOW_COLORS[ThreadLocalRandom.current().nextInt(GLOW_COLORS.length)];
            } else {
                color = NamedTextColor.NAMES.value(setting);
                if (color == null) {
                    return;
                }
            }
            Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
            String name = "sg_glow_" + color;
            Team team = board.getTeam(name);
            if (team == null) {
                team = board.registerNewTeam(name);
            }
            team.color(color);
            glowEntry = living.getUniqueId().toString();
            team.addEntry(glowEntry);
            glowTeam = team;
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Could not color the mob's glow: " + e.getMessage());
        }
    }

    private void playSound(float volume, float pitch) {
        if (!soundsOn || preset == null || preset.sound().isEmpty()) {
            return;
        }
        for (Player p : audienceRef.get()) {
            p.playSound(p.getLocation(), preset.sound(), SoundCategory.MASTER, volume, pitch);
        }
    }

    /** The mob picks a new head: a beam/spark starts on it, or a projectile / sonic boom is fired at it. */
    private void hop(int slot, double theta) {
        beamSlot = slot;
        beamAge = 0;
        flash = 8;
        if (preset.attack() == MobPreset.Attack.PROJECTILE) {
            launch(slot);
        } else if (preset.attack() == MobPreset.Attack.SONIC) {
            boom(headCenter(slot, theta));
        }
        playSound(0.35f, 1.1f);
    }

    /** The mob commits to the winning head. */
    private void lockOn(double theta) {
        locked = true;
        beamSlot = winnerSlot;
        beamAge = 0;
        sinceFire = preset.interval(); // fire straight away for projectile / sonic attacks
        playSound(1f, 0.8f);
    }

    /** Runs every tick while the mob is attacking (during the spin and the hold after it lands). */
    private void tickAttack(double theta) {
        advanceShots(theta);
        if (beamSlot < 0) {
            return;
        }
        Location head = headCenter(beamSlot, theta);
        switch (preset.attack()) {
            case BEAM -> {
                if (beamStyle != null) {
                    drawStyledBeam(head);
                } else {
                    drawBeam(head);
                }
            }
            case LIGHTNING -> {
                if (locked || flash-- > 0) {
                    drawLightning(head);
                }
            }
            case PROJECTILE, SONIC -> {
                if (preset.attack() == MobPreset.Attack.SONIC) {
                    drawLine(head); // thin steady beam between the boom rings
                }
                if (locked && ++sinceFire >= preset.interval()) {
                    sinceFire = 0;
                    if (preset.attack() == MobPreset.Attack.PROJECTILE) {
                        launch(winnerSlot);
                    } else {
                        boom(head);
                    }
                    playSound(0.8f, 1f);
                }
            }
        }
        beamAge++;
    }

    private void emit(Particle particle, Location loc, int count, double spread, float dustSize, Color color) {
        Object data = particle == Particle.DUST ? new Particle.DustOptions(color, dustSize) : null;
        world.spawnParticle(particle, loc, count, spread, spread, spread, 0, data, true);
    }

    /** Continuous line from the mob to the head; shifts from color to color-end like a charging beam. */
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
        Location point = from.clone().add(step.clone().multiply(1.5)); // start just outside the mob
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

    /** A thin continuous line of colored dust from the mob to the head. */
    private void drawLine(Location to) {
        Location from = center.clone();
        Vector line = to.toVector().subtract(from.toVector());
        double length = line.length();
        if (length < 0.5) {
            return;
        }
        Vector step = line.clone().normalize().multiply(0.4);
        Location point = from.clone().add(step.clone().multiply(1.5));
        int count = (int) (length / 0.4) - 1;
        for (int i = 0; i < count; i++) {
            emit(Particle.DUST, point, 1, 0, 1.2f, preset.color());
            point.add(step);
        }
    }

    /** A jagged line of sparks that flickers every tick. */
    private void drawLightning(Location to) {
        Location from = center.clone();
        Vector line = to.toVector().subtract(from.toVector());
        double length = line.length();
        if (length < 0.5) {
            return;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Vector step = line.clone().normalize().multiply(0.5);
        Location point = from.clone().add(step.clone().multiply(1.5));
        int count = (int) (length / 0.5) - 1;
        for (int i = 0; i < count; i++) {
            Location jag = point.clone().add(random.nextDouble(-0.3, 0.3), random.nextDouble(-0.3, 0.3),
                    random.nextDouble(-0.3, 0.3));
            emit(preset.particle(), jag, preset.thickness(), 0.05, 1.3f, preset.color());
            point.add(step);
        }
    }

    /** Sonic boom rings spaced along the line to the head. */
    private void boom(Location to) {
        Location from = center.clone();
        Vector line = to.toVector().subtract(from.toVector());
        double length = line.length();
        if (length < 1.0) {
            return;
        }
        Vector step = line.clone().normalize().multiply(1.5);
        Location point = from.clone().add(step);
        int count = (int) (length / 1.5) - 1;
        for (int i = 0; i < count; i++) {
            emit(preset.particle(), point, 1, 0, 1.5f, preset.color());
            point.add(step);
        }
        emit(preset.impact(), to, 1, 0, 1.5f, preset.color());
    }

    private void launch(int slot) {
        shots.add(new Shot(center.clone(), slot));
    }

    /** Moves the flying projectiles toward their (moving) heads and bursts them on arrival. */
    private void advanceShots(double theta) {
        final double speed = 1.3;
        for (java.util.Iterator<Shot> it = shots.iterator(); it.hasNext(); ) {
            Shot shot = it.next();
            Location head = headCenter(shot.slot, theta);
            Vector toHead = head.toVector().subtract(shot.pos.toVector());
            double distance = toHead.length();
            if (distance <= speed + 0.4) {
                impactAt(head);
                it.remove();
                continue;
            }
            Vector dir = toHead.normalize();
            shot.pos.add(dir.clone().multiply(speed));
            double spread = 0.06 * preset.thickness();
            emit(preset.particle(), shot.pos, preset.thickness(), spread, 1.8f, preset.color());
            for (int i = 1; i <= 2; i++) { // short trail so the flight reads as one object
                emit(preset.particle(), shot.pos.clone().subtract(dir.clone().multiply(0.45 * i)),
                        Math.max(1, preset.thickness() / 2), spread, 1.5f, preset.color());
            }
        }
    }

    private void impactAt(Location loc) {
        emit(preset.impact(), loc, 20 + preset.thickness() * 3, 0.45, 2f, preset.color());
    }

    /**
     * The wheel has landed. The attack is already locked on the winning head; hold it there for the
     * given time (effects.beam-seconds), then run the callback. Without a mob, or with a zero
     * duration, the callback runs right away.
     */
    public void beam(int ticks, boolean sounds, Supplier<Collection<Player>> audience, Runnable after) {
        if (!attacksOn || mob == null || !mob.isValid() || ticks <= 0) {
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
                tickAttack(finalTheta); // redraws the beam / fires again every tick while holding on the winner
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void stopAttack() {
        shots.clear();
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
        if (glowTeam != null && glowEntry != null) {
            try {
                glowTeam.removeEntry(glowEntry);
            } catch (RuntimeException ignored) {
                // team already gone
            }
        }
        if (mob != null && mob.isValid()) {
            mob.remove();
        }
        stands.clear();
        extras.clear();
        if (active) {
            active = false;
            plugin.wheelEnded();
        }
    }
}
