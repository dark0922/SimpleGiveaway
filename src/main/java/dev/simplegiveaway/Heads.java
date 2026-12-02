package dev.simplegiveaway;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.profile.PlayerProfile;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Builds the player-head items for the wheel. Bedrock players get a plain (Steve) head. */
public final class Heads {
    private Heads() {
    }

    /** Looks up skins (3 second cap each) so offline entrants still get a real head when possible. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static CompletableFuture<Map<UUID, PlayerProfile>> load(Collection<Entrant> list) {
        Map<UUID, CompletableFuture<PlayerProfile>> futures = new HashMap<>();
        for (Entrant e : list) {
            if (e.bedrock() || futures.containsKey(e.uuid())) {
                continue;
            }
            PlayerProfile base = Bukkit.createPlayerProfile(e.uuid(), e.name());
            CompletableFuture<PlayerProfile> lookup = base.update().thenApply(p -> (PlayerProfile) p);
            futures.put(e.uuid(), lookup
                    .completeOnTimeout(base, 3, TimeUnit.SECONDS)
                    .exceptionally(ex -> base));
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
