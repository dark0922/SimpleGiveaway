package dev.simplegiveaway;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.profile.PlayerProfile;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Holds the single active giveaway. It only remembers entries and picks a winner; prizes are
 * handed over by the host by hand, and nothing is saved between giveaways.
 */
public final class GiveawayManager {
    public enum State { IDLE, OPEN, CLOSING, SPINNING }

    private final SimpleGiveawayPlugin plugin;
    private final Map<UUID, Entrant> entries = new LinkedHashMap<>();

    private State state = State.IDLE;
    private UUID hostId;
    private String hostName = "";
    private String prize = "";
    private UUID runner;
    private Location origin;
    private Location startSpot; // where the host stood at /gstart: the wheel goes here if the host is offline at auto-close
    private BukkitTask autoCancel;
    private BukkitTask autoClose;
    private long autoCloseAt; // epoch millis when the queue closes by itself (0 = none)
    // Hosts who were offline when their giveaway finished: they get told who won when they rejoin.
    private final Map<UUID, String[]> missedWinners = new HashMap<>();
    private BukkitTask hudTask;
    private String lastHudKey = "";
    private int closingLeft;
    private boolean wheelSpinning; // true from the moment the wheel appears until the giveaway resets
    private BukkitTask countdown;
    private boolean wheelActive;   // a wheel (real or test) is in the world: from spawn until it despawns
    private boolean testMode;      // the running "giveaway" is a /giveaway test (fake entrants, only the tester sees it)
    private UUID testerId;
    private String testBlock;
    private String testBeam;

    public GiveawayManager(SimpleGiveawayPlugin plugin) {
        this.plugin = plugin;
    }

    private Msg msg() {
        return plugin.msg();
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    // ------------------------------------------------------------------ commands

    public void start(Player host, String prizeText) {
        if (state != State.IDLE) {
            msg().send(host, "already-running");
            return;
        }
        state = State.OPEN;
        wheelSpinning = false;
        hostId = host.getUniqueId();
        hostName = host.getName();
        startSpot = host.getLocation().clone();
        prize = prizeText;
        entries.clear();
        String key = prizeText.isEmpty() ? "start-broadcast-noprize" : "start-broadcast";
        Bukkit.broadcast(msg().get(key, "prize", prizeText, "host", host.getName()));
        scheduleAutoCancel();
        startHud();
        refreshHud(); // show it in the same instant as the start announcement
    }

    public void enter(Player player) {
        if (state == State.IDLE || testMode) {
            msg().send(player, "no-giveaway");
            return;
        }
        if (state == State.SPINNING) {
            msg().send(player, "entries-locked");
            return;
        }
        UUID id = player.getUniqueId();
        if (id.equals(hostId)) {
            msg().send(player, "host-cannot-enter");
            return;
        }
        if (entries.containsKey(id)) {
            msg().send(player, "already-entered");
            return;
        }
        Entrant joined = new Entrant(id, player.getName(), Bedrock.isBedrock(id));
        entries.put(id, joined);
        if (state == State.CLOSING) {
            Heads.prefetch(List.of(joined)); // joined during the countdown: start loading the skin now
        }
        msg().send(player, "entered", "count", String.valueOf(entries.size()));
        playTo(player, "effects.join-sound", 1.0f); // XP level-up ding, only for the player who joined
        refreshHud();
    }

    public void withdraw(Player player) {
        if (state == State.IDLE || testMode) {
            msg().send(player, "no-giveaway");
            return;
        }
        if (state == State.SPINNING) {
            msg().send(player, "entries-locked");
            return;
        }
        if (entries.remove(player.getUniqueId()) == null) {
            msg().send(player, "not-entered");
            return;
        }
        msg().send(player, "withdrew");
        refreshHud();
    }

    /** For /giveaway: {state, host, prize, entries} of the active giveaway, or null when there is none (a test is only visible to its tester). */
    public String[] statusInfo(CommandSender viewer) {
        if (state == State.IDLE) {
            return null;
        }
        if (testMode && !(viewer instanceof Player p && p.getUniqueId().equals(testerId))) {
            return null;
        }
        String friendly = switch (state) {
            case OPEN -> "Entries open";
            case CLOSING -> "Closing";
            default -> "Locked";
        };
        return new String[]{friendly, hostName, prize.isEmpty() ? "-" : prize, testMode ? "TEST" : String.valueOf(entries.size())};
    }

    public void status(CommandSender sender) {
        if (state == State.IDLE) {
            msg().send(sender, "no-giveaway");
            return;
        }
        msg().send(sender, "status",
                "state", state.name().toLowerCase(),
                "host", hostName,
                "prize", prize.isEmpty() ? "-" : prize,
                "count", String.valueOf(entries.size()));
        if (canControl(sender) && !entries.isEmpty()) {
            String names = entries.values().stream().map(this::displayName).limit(40).collect(Collectors.joining(", "));
            msg().send(sender, "status-entries", "names", names);
        }
    }

    public void close(CommandSender sender) {
        if (state == State.IDLE) {
            msg().send(sender, "no-giveaway");
            return;
        }
        if (!canControl(sender)) {
            msg().send(sender, "no-permission");
            return;
        }
        if (state != State.OPEN) {
            msg().send(sender, "too-late");
            return;
        }
        if (!(sender instanceof Player player)) {
            msg().send(sender, "players-only");
            return;
        }
        if (wheelActive) { // hard lock: the previous wheel is still in the world
            msg().send(sender, "wheel-busy");
            return;
        }
        int min = cfg().getInt("settings.minimum-entries", 2);
        if (entries.size() < min) {
            msg().send(sender, "not-enough", "count", String.valueOf(entries.size()), "min", String.valueOf(min));
            return;
        }
        beginCountdown(player);
    }

    /** /gclose: countdown (entries still open), then lock, then the wheel. Also used by /giveaway test. */
    private void beginCountdown(Player player) {
        state = State.CLOSING;
        Heads.prefetch(entries.values()); // start loading skins now so the wheel can appear on time
        closingLeft = Math.max(1, cfg().getInt("settings.countdown-seconds", 3));
        runner = player == null ? null : player.getUniqueId();
        Player hostNow = hostId == null ? null : Bukkit.getPlayer(hostId);
        // Host offline (auto-close): spin where the host last stood; otherwise in front of whoever closed it.
        origin = player != null ? player.getLocation().clone()
                : hostNow != null ? hostNow.getLocation().clone() : startSpot.clone();
        cancelAutoCancel();

        int seconds = Math.max(1, cfg().getInt("settings.countdown-seconds", 3));
        long interval = Math.max(5L, cfg().getLong("settings.countdown-interval-ticks", 20L));
        BukkitRunnable ticker = new BukkitRunnable() {
            int left = seconds;

            @Override
            public void run() {
                if (left > 0) {
                    // ticking: gets a little higher as the countdown runs out
                    playAudience("effects.countdown-sound", 1.0f + (seconds - left) * 0.25f);
                    closingLeft = left;
                    refreshHud();
                    left--;
                } else {
                    cancel();
                    lock();
                }
            }
        };
        // One chat notice that entries are closing (everyone, so last people can still join); the HUD shows "Closing".
        Component closeNotice = msg().get("closing", "seconds", String.valueOf(seconds));
        if (testMode && player != null) {
            player.sendMessage(closeNotice);
        } else {
            Bukkit.broadcast(closeNotice);
        }
        ticker.run(); // the first tick (sound + HUD) goes out in the same instant as the command
        countdown = ticker.runTaskTimer(plugin, interval, interval);
    }

    public void cancel(CommandSender sender) {
        if (state == State.IDLE) {
            msg().send(sender, "no-giveaway");
            return;
        }
        if (!canControl(sender)) {
            msg().send(sender, "no-permission");
            return;
        }
        boolean manager = sender.hasPermission("giveaway.manage");
        if (state == State.SPINNING || (state == State.CLOSING && !manager)) {
            msg().send(sender, "too-late");
            return;
        }
        Collection<Player> audience = audience();
        Component message = msg().get("cancelled");
        for (Player p : audience) {
            p.sendMessage(message);
        }
        if (!(sender instanceof Player sp && audience.contains(sp))) {
            sender.sendMessage(message);
        }
        reset();
    }

    public void remove(CommandSender sender, String name) {
        if (state == State.IDLE) {
            msg().send(sender, "no-giveaway");
            return;
        }
        if (!canControl(sender)) {
            msg().send(sender, "no-permission");
            return;
        }
        if (state == State.SPINNING) {
            msg().send(sender, "too-late");
            return;
        }
        for (Entrant e : new ArrayList<>(entries.values())) {
            if (e.name().equalsIgnoreCase(name) || displayName(e).equalsIgnoreCase(name)) {
                entries.remove(e.uuid());
                refreshHud();
                msg().send(sender, "removed", "player", displayName(e));
                return;
            }
        }
        msg().send(sender, "unknown-player", "player", name);
    }

    /** Admin test: runs the whole wheel with fake entrants for the sender only. */
    private final java.util.Set<UUID> fakeIds = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public void test(Player player, int count, String blockKey, String beamKey) {
        // Hard locks: no test while a giveaway/test is running or a wheel is still in the world.
        if (state != State.IDLE) {
            msg().send(player, testMode ? "test-busy" : "already-running");
            return;
        }
        if (wheelActive) {
            msg().send(player, "wheel-busy");
            return;
        }
        // A test is a real giveaway with fake entrants: same HUD, countdown, sounds, lock and wheel.
        entries.clear();
        fakeIds.clear();
        for (int i = 1; i <= count; i++) {
            Entrant fake = new Entrant(UUID.randomUUID(), "Test" + i, false);
            fakeIds.add(fake.uuid());
            Heads.markNoLookup(fake.uuid());
            entries.put(fake.uuid(), fake);
        }
        state = State.OPEN; // must not stay IDLE or the HUD stops itself right away
        testMode = true;
        testerId = player.getUniqueId();
        testBlock = blockKey;
        testBeam = beamKey;
        wheelSpinning = false;
        hostId = player.getUniqueId();
        hostName = player.getName();
        prize = "Test Prize";
        msg().send(player, "test-started", "count", String.valueOf(count));
        startHud();
        refreshHud();
        beginCountdown(player);
    }

    public List<String> entryNames() {
        return entries.values().stream().map(this::displayName).collect(Collectors.toList());
    }

    public void shutdown() {
        if (countdown != null) {
            countdown.cancel();
        }
        cancelAutoCancel();
    }

    // ------------------------------------------------------------------ flow

    private void lock() {
        int min = cfg().getInt("settings.minimum-entries", 2);
        if (!testMode && entries.size() < min) {
            // People withdrew during the countdown: go back to open instead of failing the giveaway.
            sendAudience("lock-failed", "count", String.valueOf(entries.size()), "min", String.valueOf(min));
            state = State.OPEN;
            runner = null;
            countdown = null;
            scheduleAutoCancel();
            refreshHud();
            return;
        }
        state = State.SPINNING; // entries are locked from here on
        refreshHud();           // action bar switches to "Locked" in the same instant as the chat message
        Heads.prefetch(entries.values());
        playAudience("effects.lock-sound", 1.0f); // villager trade "hmm-hm" when the queue locks
        long delay = Math.max(1L, cfg().getLong("settings.lock-delay-ticks", 30L));
        Bukkit.getScheduler().runTaskLater(plugin, this::spin, delay);
    }

    private void spin() {
        List<Entrant> all = new ArrayList<>(entries.values());
        if (all.isEmpty()) {
            reset();
            return;
        }
        Entrant winner = all.get(ThreadLocalRandom.current().nextInt(all.size()));
        String prizeText = prize;
        String host = hostName;
        int total = all.size();
        Set<UUID> notify = new LinkedHashSet<>();
        if (hostId != null) {
            notify.add(hostId);
        }
        if (runner != null) {
            notify.add(runner);
        }
        final Player tester = testMode && testerId != null ? Bukkit.getPlayer(testerId) : null;
        runSequence(origin, all, winner, this::audience, prizeText, notify, () -> {
            if (!testMode) {
                log("host=" + host + " | prize=" + (prizeText.isEmpty() ? "-" : prizeText)
                        + " | entries=" + total + " | winner=" + displayName(winner) + " (" + winner.uuid() + ")");
            }
            reset();
        }, testMode ? testBlock : null, testMode ? testBeam : null,
                tester == null ? null : info -> tester.sendMessage(net.kyori.adventure.text.Component.text(
                        "[Giveaway] " + info, net.kyori.adventure.text.format.NamedTextColor.GRAY)));
    }

    /** Builds the wheel, spins it, then announces the winner. Shared by real giveaways and /giveaway test. */
    private void runSequence(Location spot, List<Entrant> all, Entrant winner, Supplier<Collection<Player>> audience,
                             String prizeText, Collection<UUID> notify, Runnable after) {
        runSequence(spot, all, winner, audience, prizeText, notify, after, null, null, null);
    }

    /** blockOverride and info are only used by /giveaway test (preview a specific block; report what ran). */
    private void runSequence(Location spot, List<Entrant> all, Entrant winner, Supplier<Collection<Player>> audience,
                             String prizeText, Collection<UUID> notify, Runnable after, String blockOverride,
                             String beamOverride, java.util.function.Consumer<String> info) {
        int ringMax = Math.max(3, cfg().getInt("wheel.ring-size", 12));
        int minSlots = Math.max(3, cfg().getInt("wheel.min-slots", 8));
        final List<Entrant> ring = buildRing(all, winner, ringMax, minSlots);

        List<Integer> winnerSlots = new ArrayList<>();
        for (int i = 0; i < ring.size(); i++) {
            if (ring.get(i).uuid().equals(winner.uuid())) {
                winnerSlots.add(i);
            }
        }
        final int winnerSlot = winnerSlots.get(ThreadLocalRandom.current().nextInt(winnerSlots.size()));

        Heads.load(ring).whenComplete((profiles, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
            Map<UUID, PlayerProfile> safe = profiles != null ? profiles : new HashMap<>();
            List<ItemStack> heads = new ArrayList<>();
            for (Entrant e : ring) {
                heads.add(Heads.build(e, safe));
            }

            CenterBlock preset = CenterBlock.choose(plugin, cfg(), blockOverride != null ? blockOverride : cfg().getString("wheel.center-block", "random"));
            BeamStyles.Style beam = BeamStyles.choose(beamOverride != null ? beamOverride : cfg().getString("wheel.beam", "random"));
            Wheel wheel = new Wheel(plugin, spot, ring.size(), winnerSlot, preset, beam);
            wheel.spawn(heads);
            wheelActive = true;
            wheelSpinning = true;
            refreshHud();
            String report = "Wheel: " + ring.size() + " heads (" + all.size() + " entrants), radius "
                    + cfg().getDouble("wheel.radius", 2.2) + ", " + wheel.describeCenter();
            plugin.getLogger().info(report);
            if (info != null) {
                info.accept(report);
            }

            // Chat tells everyone the wheel is spinning (a test only tells the tester); the HUD shows it to entrants.
            Component spinning = msg().get("spinning");
            if (testMode) {
                for (Player p : audience.get()) {
                    p.sendMessage(spinning);
                }
            } else {
                Bukkit.broadcast(spinning);
            }

            boolean sounds = cfg().getBoolean("effects.sounds", true);
            int ticks = Math.max(20, cfg().getInt("settings.spin-seconds", 8) * 20);
            long despawn = Math.max(1L, cfg().getLong("settings.despawn-delay-seconds", 6L) * 20L);

            int beamTicks = (int) Math.round(cfg().getDouble("effects.beam-seconds", 2.0) * 20);

            // Beam hops between heads while spinning and locks on the winner; hold it after landing, then announce.
            wheel.spin(ticks, audience, sounds, () -> wheel.beam(beamTicks, sounds, audience, () -> {
                announce(audience.get(), winner, prizeText, notify);
                fireworks(wheel.center());
                if (after != null) {
                    after.run();
                }
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    wheel.despawn();
                    wheelActive = false; // the next spin may start now
                }, despawn);
            }));
        }));
    }

    /** Few entrants: heads repeat so the ring looks full. Many: a sample that always includes the winner. */
    private List<Entrant> buildRing(List<Entrant> all, Entrant winner, int ringMax, int minSlots) {
        List<Entrant> ring = new ArrayList<>();
        if (all.size() >= ringMax) {
            List<Entrant> others = new ArrayList<>(all);
            others.remove(winner);
            Collections.shuffle(others);
            ring.add(winner);
            ring.addAll(others.subList(0, ringMax - 1));
            Collections.shuffle(ring);
        } else {
            int size = Math.max(all.size(), minSlots);
            List<Entrant> pool = new ArrayList<>(all);
            Collections.shuffle(pool);
            while (ring.size() < size) {
                ring.add(pool.get(ring.size() % pool.size()));
            }
        }
        return ring;
    }

    private void announce(Collection<Player> audience, Entrant winner, String prizeText, Collection<UUID> notify) {
        stopHud();
        String name = displayName(winner);
        boolean hasPrize = !prizeText.isEmpty();
        Component title = msg().get("win-title", "winner", name, "prize", prizeText);
        Component subtitle = msg().get(hasPrize ? "win-subtitle" : "win-subtitle-noprize", "winner", name, "prize", prizeText);
        Title screen = Title.title(title, subtitle,
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(5), Duration.ofSeconds(1)));

        for (Player p : audience) {
            if (cfg().getBoolean("effects.title", true)) {
                p.showTitle(screen);
            }
            // winner: happy villager, everyone else who entered: sad wolf, the host: the fanfare
            String soundKey = p.getUniqueId().equals(winner.uuid()) ? "effects.win-sound"
                    : entries.containsKey(p.getUniqueId()) ? "effects.lose-sound" : "effects.host-sound";
            playTo(p, soundKey, 1.0f);
        }
        showWinnerHud(audience, name);
        if (testMode && testerId != null) { // fake entrants can't hear anything, so preview both sounds for the tester
            Player tester = Bukkit.getPlayer(testerId);
            if (tester != null) {
                tester.sendMessage(msg().get("test-sounds"));
                Bukkit.getScheduler().runTaskLater(plugin, () -> playTo(tester, "effects.win-sound", 1.0f), 30L);
                Bukkit.getScheduler().runTaskLater(plugin, () -> playTo(tester, "effects.lose-sound", 1.0f), 70L);
            }
        }

        // Host offline right now: remember the winner so they are told when they rejoin.
        if (!testMode && hostId != null && Bukkit.getPlayer(hostId) == null) {
            missedWinners.put(hostId, new String[]{name, prizeText});
        }

        // Private note for the host: who to pay out, and whether they're offline.
        boolean fake = fakeIds.contains(winner.uuid()); // /giveaway test winners are not real players
        boolean offline = !fake && Bukkit.getPlayer(winner.uuid()) == null;
        for (UUID id : notify) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                String key = fake ? "test-winner" : offline ? "winner-offline" : "host-note";
                p.sendMessage(msg().get(key, "winner", name, "prize", prizeText));
            }
        }
    }

    /** One look for a rocket: effect layers (type + colors) and an optional fade. Creeper faces and huge balls are left out on purpose. */
    private record Look(FireworkEffect.Type type, Color[] colors, Color[] fade, boolean trail, boolean flicker) {
        FireworkEffect effect() {
            return FireworkEffect.builder().with(type).withColor(colors).withFade(fade).trail(trail).flicker(flicker).build();
        }
    }

    private static final Color PINK = Color.fromRGB(255, 105, 180);
    private static final Color GOLD = Color.fromRGB(255, 200, 40);
    private static final Color TEAL = Color.fromRGB(0, 200, 190);
    private static final Color SKY = Color.fromRGB(90, 170, 255);
    private static final Color LIME = Color.fromRGB(150, 255, 80);

    private static final List<Look[]> SHOWS = List.of(
            new Look[]{new Look(FireworkEffect.Type.BURST, new Color[]{GOLD, Color.ORANGE}, new Color[]{Color.WHITE}, true, true)},
            new Look[]{new Look(FireworkEffect.Type.STAR, new Color[]{Color.RED, Color.ORANGE}, new Color[]{Color.YELLOW}, false, true)},
            new Look[]{new Look(FireworkEffect.Type.BALL, new Color[]{Color.GREEN, LIME}, new Color[]{Color.WHITE}, false, false)},
            new Look[]{new Look(FireworkEffect.Type.STAR, new Color[]{TEAL, Color.AQUA}, new Color[]{SKY}, true, false)},
            new Look[]{new Look(FireworkEffect.Type.BURST, new Color[]{Color.PURPLE, Color.FUCHSIA}, new Color[]{Color.WHITE}, true, false)},
            new Look[]{new Look(FireworkEffect.Type.BALL, new Color[]{Color.WHITE, Color.SILVER}, new Color[]{Color.GRAY}, false, true)},
            new Look[]{new Look(FireworkEffect.Type.STAR, new Color[]{PINK, Color.FUCHSIA}, new Color[]{Color.WHITE}, true, true)},
            // two-layer rockets: a wide burst with a bright sparkle inside
            new Look[]{new Look(FireworkEffect.Type.BURST, new Color[]{GOLD}, new Color[]{Color.ORANGE}, true, false),
                    new Look(FireworkEffect.Type.STAR, new Color[]{Color.WHITE}, new Color[]{Color.YELLOW}, false, true)},
            new Look[]{new Look(FireworkEffect.Type.BALL, new Color[]{Color.AQUA}, new Color[]{Color.BLUE}, true, false),
                    new Look(FireworkEffect.Type.BURST, new Color[]{Color.WHITE}, new Color[]{SKY}, false, true)});

    /**
     * A staggered show: rockets launch from a wide ring around the wheel, in waves, with different flight
     * lengths (power 1-3) so they burst at different heights, and different colors and shapes.
     */
    private void fireworks(Location where) {
        if (!cfg().getBoolean("effects.fireworks", true)) {
            return;
        }
        World world = where.getWorld();
        if (world == null) {
            return;
        }
        int count = Math.max(1, cfg().getInt("effects.firework-count", 12));
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double radius = cfg().getDouble("wheel.radius", 7.0);
        for (int i = 0; i < count; i++) {
            long delay = 2L + i * 5L + random.nextInt(4);            // spread over a few seconds
            int power = new int[]{1, 1, 2, 2, 2, 3}[random.nextInt(6)]; // short, medium and tall flights
            double angle = random.nextDouble(0, Math.PI * 2);
            double dist = radius + random.nextDouble(2, 9);          // outside the wheel, near and far
            Look[] look = SHOWS.get(random.nextInt(SHOWS.size()));
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                double x = where.getX() + Math.cos(angle) * dist;
                double z = where.getZ() + Math.sin(angle) * dist;
                double y = Math.min(world.getHighestBlockYAt((int) Math.floor(x), (int) Math.floor(z)) + 1, where.getY() - 2);
                Firework firework = world.spawn(new Location(world, x, y, z), Firework.class);
                FireworkMeta meta = firework.getFireworkMeta();
                for (Look l : look) {
                    meta.addEffect(l.effect());
                }
                meta.setPower(power);
                firework.setFireworkMeta(meta);
                firework.getPersistentDataContainer().set(plugin.fireworkKey(), PersistentDataType.BYTE, (byte) 1);
            }, delay);
        }
        // Finale: three gold bursts close together, right as the show ends.
        long finale = 2L + count * 5L + 12L;
        for (int k = 0; k < 3; k++) {
            final int n = k;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                double a = n * (Math.PI * 2 / 3);
                Location at = new Location(world, where.getX() + Math.cos(a) * (radius + 3), where.getY() - 2, where.getZ() + Math.sin(a) * (radius + 3));
                Firework firework = world.spawn(at, Firework.class);
                FireworkMeta meta = firework.getFireworkMeta();
                meta.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BURST).withColor(GOLD, Color.ORANGE)
                        .withFade(Color.WHITE).trail(true).flicker(true).build());
                meta.setPower(1);
                firework.setFireworkMeta(meta);
                firework.getPersistentDataContainer().set(plugin.fireworkKey(), PersistentDataType.BYTE, (byte) 1);
            }, finale + n * 3L);
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Host, or anyone with giveaway.manage (the backup). */
    private boolean canControl(CommandSender sender) {
        if (sender.hasPermission("giveaway.manage")) {
            return true;
        }
        return sender instanceof Player p && p.getUniqueId().equals(hostId) && p.hasPermission("giveaway.host");
    }

    /** Called when a player joins: a host who missed the end of their giveaway is told who won. */
    public void deliverMissedWinner(Player player) {
        String[] info = missedWinners.get(player.getUniqueId());
        if (info == null) {
            return;
        }
        if (state != State.IDLE && player.getUniqueId().equals(hostId)) {
            return; // their giveaway is still running (e.g. they rejoined before the spin ended): nothing to report yet
        }
        missedWinners.remove(player.getUniqueId());
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                msg().send(player, "host-missed-winner", "winner", info[0], "prize", info[1]);
            }
        }, 40L); // after the join messages
    }

    /** Online entrants plus the host and whoever ran /gclose. */
    private Collection<Player> audience() {
        Set<Player> set = new LinkedHashSet<>();
        for (UUID id : entries.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                set.add(p);
            }
        }
        if (hostId != null) {
            Player host = Bukkit.getPlayer(hostId);
            if (host != null) {
                set.add(host);
            }
        }
        if (runner != null) {
            Player r = Bukkit.getPlayer(runner);
            if (r != null) {
                set.add(r);
            }
        }
        return set;
    }

    /** The HUD shows the winner for a few seconds while the title is on screen, then clears. */
    private void showWinnerHud(Collection<Player> audience, String name) {
        if (!cfg().getBoolean("hud.enabled", true)) {
            return;
        }
        List<Player> viewers = new ArrayList<>(audience);
        Component bar = msg().get("hud-winner", "winner", name);
        for (int tick = 0; tick <= 80; tick += 40) { // action bars fade after ~3s, so refresh it
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                for (Player p : viewers) {
                    if (p.isOnline()) {
                        p.sendActionBar(bar);
                    }
                }
            }, tick);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (Player p : viewers) {
                if (p.isOnline()) {
                    p.sendActionBar(Component.empty());
                }
            }
        }, 130L);
    }

    /** Plays a configured sound to one player (respects effects.sounds; empty = none). */
    private void playTo(Player p, String path, float pitch) {
        if (!cfg().getBoolean("effects.sounds", true)) {
            return;
        }
        String sound = cfg().getString(path, "");
        if (sound != null && !sound.isBlank()) {
            p.playSound(p.getLocation(), sound, SoundCategory.MASTER, 1f, pitch);
        }
    }

    private void playAudience(String path, float pitch) {
        if (!cfg().getBoolean("effects.sounds", true)) {
            return;
        }
        String sound = cfg().getString(path, "");
        if (sound == null || sound.isBlank()) {
            return;
        }
        for (Player p : audience()) {
            p.playSound(p.getLocation(), sound, SoundCategory.MASTER, 1f, pitch);
        }
    }

    private void sendAudience(String key, String... pairs) {
        Component component = msg().get(key, pairs);
        for (Player p : audience()) {
            p.sendMessage(component);
        }
    }

    private String displayName(Entrant e) {
        String name = e.name();
        String prefix = cfg().getString("settings.bedrock-prefix", ".");
        if (e.bedrock() && prefix != null && !prefix.isEmpty() && name.startsWith(prefix)) {
            name = name.substring(prefix.length());
        }
        return name;
    }

    private void scheduleAutoCancel() {
        cancelAutoCancel();
        // Nobody ran /gclose: close the queue by itself (same sequence as /gclose, run as the host).
        double closeMinutes = cfg().getDouble("settings.auto-close-minutes", 1);
        if (closeMinutes > 0) {
            autoCloseAt = System.currentTimeMillis() + Math.round(closeMinutes * 60000L);
            autoClose = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                autoClose = null;
                autoCloseAt = 0;
                if (state != State.OPEN || testMode) {
                    return;
                }
                int min = cfg().getInt("settings.minimum-entries", 2);
                if (entries.size() < min) {
                    // Nobody closed it and too few people joined: the giveaway ends (minimum entries is the rule).
                    sendAudience("cancelled-min", "count", String.valueOf(entries.size()), "min", String.valueOf(min));
                    Player h = hostId == null ? null : Bukkit.getPlayer(hostId);
                    if (h != null && !audience().contains(h)) {
                        msg().send(h, "cancelled-min", "count", String.valueOf(entries.size()), "min", String.valueOf(min));
                    }
                    reset();
                    return;
                }
                if (wheelActive) {
                    scheduleAutoCancel(); // a wheel is still clearing: try again shortly
                    return;
                }
                Player host = hostId == null ? null : Bukkit.getPlayer(hostId);
                beginCountdown(host); // host offline: null is fine, the wheel spawns at the /gstart spot
            }, Math.round(closeMinutes * 1200L));
        }
        int minutes = cfg().getInt("settings.auto-cancel-minutes", 120);
        if (minutes <= 0) {
            return;
        }
        autoCancel = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (state == State.OPEN) {
                sendAudience("cancelled-auto");
                reset();
            }
        }, minutes * 1200L);
    }

    private void cancelAutoCancel() {
        autoCloseAt = 0;
        if (autoClose != null) {
            autoClose.cancel();
            autoClose = null;
        }
        if (autoCancel != null) {
            autoCancel.cancel();
            autoCancel = null;
        }
    }

    // ------------------------------------------------------------------ action bar HUD

    /** Shows "Giveaway | Entries: N" above the hotbar to the host and the entrants, refreshed every second. */
    private void startHud() {
        stopHud();
        lastHudKey = "";
        if (!cfg().getBoolean("hud.enabled", true)) {
            return;
        }
        hudTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshHud, 0L, 10L);
    }

    private void refreshHud() {
        if (hudTask == null) {
            return;
        }
        if (state == State.IDLE) {
            stopHud();
            return;
        }
        String key = switch (state) {
            case CLOSING -> "hud-closing";                                 // /gclose countdown: last chance to join
            case SPINNING -> wheelSpinning ? "hud-spinning" : "hud-locked"; // locked during the delay, then spinning
            default -> "hud-open";
        };
        Component bar = msg().get(key, "count", testMode ? "TEST" : String.valueOf(entries.size()), "seconds", String.valueOf(closingLeft));
        Player host = hostId == null ? null : Bukkit.getPlayer(hostId);
        if (cfg().getBoolean("log.debug", true) && !key.equals(lastHudKey)) {
            lastHudKey = key;
            plugin.getLogger().info("[HUD] " + key + " -> " + hudViewers().size() + " viewer(s), state=" + state
                    + ", entries=" + entries.size() + (testMode ? " (test)" : ""));
        }
        boolean hostTimer = host != null && !testMode && state == State.OPEN && autoCloseAt > 0;
        for (Player p : hudViewers()) {
            if (hostTimer && p.equals(host)) {
                continue; // the host gets the timer version below
            }
            p.sendActionBar(bar);
        }
        if (hostTimer) {
            long left = Math.max(0, (autoCloseAt - System.currentTimeMillis() + 999) / 1000);
            String time = (left / 60) + ":" + String.format("%02d", left % 60);
            host.sendActionBar(msg().get("hud-host-open", "count", String.valueOf(entries.size()), "time", time));
        }
    }

    /** /giveaway hud: shows what the HUD is doing and sends the sender a sample bar. */
    public void hudDiagnostics(CommandSender sender) {
        sender.sendMessage(Component.text("[Giveaway] HUD enabled=" + cfg().getBoolean("hud.enabled", true)
                + ", running=" + (hudTask != null) + ", state=" + state + ", viewers=" + hudViewers().size()
                + ", entries=" + entries.size() + ", test=" + testMode + ", auto-close="
                + cfg().getDouble("settings.auto-close-minutes", 1) + "min",
                net.kyori.adventure.text.format.NamedTextColor.GRAY));
        if (sender instanceof Player p) {
            p.sendActionBar(msg().get("hud-open", "count", "12", "seconds", "3"));
            p.sendMessage(Component.text("[Giveaway] A sample action bar was just sent to you (above your hotbar).",
                    net.kyori.adventure.text.format.NamedTextColor.GRAY));
        }
    }

    /** Only players who joined the giveaway see the bar (the host only if hud.show-host is on). */
    private Collection<Player> hudViewers() {
        Set<Player> set = new LinkedHashSet<>();
        for (UUID id : entries.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                set.add(p);
            }
        }
        if ((testMode || cfg().getBoolean("hud.show-host", false) || cfg().getDouble("settings.auto-close-minutes", 1) > 0) && hostId != null) {
            Player host = Bukkit.getPlayer(hostId);
            if (host != null) {
                set.add(host);
            }
        }
        return set;
    }

    private void stopHud() {
        if (hudTask != null) {
            hudTask.cancel();
            hudTask = null;
            for (Player p : hudViewers()) {
                p.sendActionBar(Component.empty()); // clears the last message right away
            }
        }
    }

    private void reset() {
        stopHud();
        Heads.clearCache();
        wheelSpinning = false;
        testMode = false;
        testerId = null;
        testBlock = null;
        testBeam = null;
        fakeIds.clear();
        if (countdown != null) {
            countdown.cancel();
            countdown = null;
        }
        cancelAutoCancel();
        entries.clear();
        state = State.IDLE;
        hostId = null;
        hostName = "";
        prize = "";
        runner = null;
        origin = null;
        startSpot = null;
    }

    private void log(String line) {
        if (!cfg().getBoolean("log.enabled", true)) {
            return;
        }
        Path file = plugin.getDataFolder().toPath().resolve("giveaways.log");
        String text = Instant.now() + " | " + line + System.lineSeparator();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(file, text, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                plugin.getLogger().warning("Could not write giveaways.log: " + e.getMessage());
            }
        });
    }
}
