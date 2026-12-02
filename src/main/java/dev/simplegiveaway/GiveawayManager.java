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
    private BukkitTask autoCancel;
    private BukkitTask countdown;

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
        hostId = host.getUniqueId();
        hostName = host.getName();
        prize = prizeText;
        entries.clear();
        String key = prizeText.isEmpty() ? "start-broadcast-noprize" : "start-broadcast";
        Bukkit.broadcast(msg().get(key, "prize", prizeText, "host", host.getName()));
        scheduleAutoCancel();
    }

    public void enter(Player player) {
        if (state == State.IDLE) {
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
        entries.put(id, new Entrant(id, player.getName(), Bedrock.isBedrock(id)));
        msg().send(player, "entered", "count", String.valueOf(entries.size()));
    }

    public void withdraw(Player player) {
        if (state == State.IDLE) {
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
        int min = cfg().getInt("settings.minimum-entries", 2);
        if (entries.size() < min) {
            msg().send(sender, "not-enough", "count", String.valueOf(entries.size()), "min", String.valueOf(min));
            return;
        }

        state = State.CLOSING;
        runner = player.getUniqueId();
        origin = player.getLocation().clone();
        cancelAutoCancel();

        int seconds = Math.max(1, cfg().getInt("settings.countdown-seconds", 5));
        countdown = new BukkitRunnable() {
            int left = seconds;

            @Override
            public void run() {
                if (left > 0) {
                    sendAudience("closing", "seconds", String.valueOf(left));
                    left--;
                } else {
                    cancel();
                    lock();
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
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
                msg().send(sender, "removed", "player", displayName(e));
                return;
            }
        }
        msg().send(sender, "unknown-player", "player", name);
    }

    /** Admin test: runs the whole wheel with fake entrants for the sender only. */
    private final java.util.Set<UUID> fakeIds = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public void test(Player player, int count, String blockKey, String beamKey) {
        List<Entrant> all = new ArrayList<>();
        fakeIds.clear();
        for (int i = 1; i <= count; i++) {
            Entrant fake = new Entrant(UUID.randomUUID(), "Test" + i, false);
            fakeIds.add(fake.uuid());
            all.add(fake);
        }
        Entrant winner = all.get(ThreadLocalRandom.current().nextInt(all.size()));
        msg().send(player, "test-started", "count", String.valueOf(count));
        // Exactly the same sequence as a real /gclose; only the entrants are fake and only the tester sees titles/sounds.
        runSequence(player.getLocation().clone(), all, winner, () -> List.of(player), "Test Prize",
                List.of(player.getUniqueId()), null, blockKey, beamKey,
                info -> player.sendMessage(net.kyori.adventure.text.Component.text("[Giveaway] " + info,
                        net.kyori.adventure.text.format.NamedTextColor.GRAY)));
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
        if (entries.size() < min) {
            // People withdrew during the countdown: go back to open instead of failing the giveaway.
            sendAudience("lock-failed", "count", String.valueOf(entries.size()), "min", String.valueOf(min));
            state = State.OPEN;
            runner = null;
            countdown = null;
            scheduleAutoCancel();
            return;
        }
        state = State.SPINNING; // entries are locked from here on
        sendAudience("locked");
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
        runSequence(origin, all, winner, this::audience, prizeText, notify, () -> {
            log("host=" + host + " | prize=" + (prizeText.isEmpty() ? "-" : prizeText)
                    + " | entries=" + total + " | winner=" + displayName(winner) + " (" + winner.uuid() + ")");
            reset();
        });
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
            String report = "Wheel: " + ring.size() + " heads (" + all.size() + " entrants), radius "
                    + cfg().getDouble("wheel.radius", 2.2) + ", " + wheel.describeCenter();
            plugin.getLogger().info(report);
            if (info != null) {
                info.accept(report);
            }

            Component spinning = msg().get("spinning");
            for (Player p : audience.get()) {
                p.sendMessage(spinning);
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
                Bukkit.getScheduler().runTaskLater(plugin, wheel::despawn, despawn);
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
        String name = displayName(winner);
        boolean hasPrize = !prizeText.isEmpty();
        Component chat = msg().get(hasPrize ? "win-chat" : "win-chat-noprize", "winner", name, "prize", prizeText);
        Component title = msg().get("win-title", "winner", name, "prize", prizeText);
        Component subtitle = hasPrize ? msg().get("win-subtitle", "winner", name, "prize", prizeText) : Component.empty();
        Title screen = Title.title(title, subtitle,
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(5), Duration.ofSeconds(1)));

        for (Player p : audience) {
            p.sendMessage(chat);
            if (cfg().getBoolean("effects.title", true)) {
                p.showTitle(screen);
            }
            if (cfg().getBoolean("effects.sounds", true)) {
                p.playSound(p.getLocation(), "ui.toast.challenge_complete", SoundCategory.MASTER, 1f, 1f);
            }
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

    private void fireworks(Location where) {
        if (!cfg().getBoolean("effects.fireworks", true)) {
            return;
        }
        World world = where.getWorld();
        int count = cfg().getInt("effects.firework-count", 5);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            Location loc = where.clone().add(random.nextDouble(-3, 3), random.nextDouble(-1, 2), random.nextDouble(-3, 3));
            Firework firework = world.spawn(loc, Firework.class);
            FireworkMeta meta = firework.getFireworkMeta();
            meta.addEffect(FireworkEffect.builder()
                    .with(FireworkEffect.Type.BALL_LARGE)
                    .withColor(Color.YELLOW, Color.ORANGE)
                    .withFade(Color.WHITE)
                    .flicker(true)
                    .trail(true)
                    .build());
            meta.setPower(0);
            firework.setFireworkMeta(meta);
            firework.getPersistentDataContainer().set(plugin.fireworkKey(), PersistentDataType.BYTE, (byte) 1);
            Bukkit.getScheduler().runTaskLater(plugin, firework::detonate, 2L + i * 4L);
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
        if (autoCancel != null) {
            autoCancel.cancel();
            autoCancel = null;
        }
    }

    private void reset() {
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
