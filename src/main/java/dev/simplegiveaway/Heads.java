package dev.simplegiveaway;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.profile.PlayerProfile;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Builds the player-head items for the wheel. Bedrock players get a plain (Steve) head. */
public final class Heads {
    private Heads() {
    }

    // Skin lookups started early (at /gclose) are kept here so the wheel does not wait for them later.
    private static final Map<UUID, CompletableFuture<PlayerProfile>> CACHE = new ConcurrentHashMap<>();
    // Fake /giveaway test players: they get a plain head and are never looked up.
    private static final Set<UUID> NO_LOOKUP = ConcurrentHashMap.newKeySet();

    public static void markNoLookup(UUID id) {
        NO_LOOKUP.add(id);
    }

    /** Starts the skin lookups now so they are ready by the time the wheel is built. */
    public static void prefetch(Collection<Entrant> list) {
        for (Entrant e : list) {
            if (!e.bedrock() && !NO_LOOKUP.contains(e.uuid())) {
                lookup(e);
            }
        }
    }

    public static void clearCache() {
        CACHE.clear();
        NO_LOOKUP.clear();
    }

    private static CompletableFuture<PlayerProfile> lookup(Entrant e) {
        return CACHE.computeIfAbsent(e.uuid(), id -> {
            PlayerProfile base = Bukkit.createPlayerProfile(e.uuid(), e.name());
            CompletableFuture<PlayerProfile> future = base.update().thenApply(p -> (PlayerProfile) p);
            return future.completeOnTimeout(base, 3, TimeUnit.SECONDS).exceptionally(ex -> base);
        });
    }

    /** Looks up skins (3 second cap each) so offline entrants still get a real head when possible. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static CompletableFuture<Map<UUID, PlayerProfile>> load(Collection<Entrant> list) {
        Map<UUID, CompletableFuture<PlayerProfile>> futures = new HashMap<>();
        for (Entrant e : list) {
            if (e.bedrock() || NO_LOOKUP.contains(e.uuid()) || futures.containsKey(e.uuid())) {
                continue;
            }
            futures.put(e.uuid(), lookup(e));
        }
        return CompletableFuture.allOf(futures.values().toArray(new CompletableFuture[0])).thenApply(v -> {
            Map<UUID, PlayerProfile> out = new HashMap<>();
            futures.forEach((id, f) -> out.put(id, f.join()));
            return out;
        });
    }

    public static ItemStack build(Entrant e, Map<UUID, PlayerProfile> profiles) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        PlayerProfile profile = profiles.get(e.uuid());
        if (profile != null && !e.bedrock()) {
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwnerProfile(profile);
            head.setItemMeta(meta);
        }
        return head;
    }
}
