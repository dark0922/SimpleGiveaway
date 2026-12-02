package dev.simplegiveaway;

import java.util.UUID;

/** One player in a giveaway. Stored by UUID so name changes and reconnects don't matter. */
public record Entrant(UUID uuid, String name, boolean bedrock) {
}
