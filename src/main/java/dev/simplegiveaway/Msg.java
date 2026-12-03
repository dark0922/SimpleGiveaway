package dev.simplegiveaway;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;

/** Config-driven messages. Placeholders are passed as key/value pairs and are never parsed as tags. */
public final class Msg {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final SimpleGiveawayPlugin plugin;

    public Msg(SimpleGiveawayPlugin plugin) {
        this.plugin = plugin;
    }

    public Component get(String key, String... pairs) {
        // No fallback argument here: a missing key then falls back to the jar's default text, so new messages work right after an update.
        String raw = plugin.getConfig().getString("messages." + key);
        if (raw == null) {
            raw = "<red>Missing message: " + key;
        }
        TagResolver.Builder builder = TagResolver.builder();
        builder.resolver(Placeholder.parsed("prefix", plugin.getConfig().getString("messages.prefix", "")));
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            builder.resolver(Placeholder.unparsed(pairs[i], pairs[i + 1]));
        }
        return MM.deserialize(raw, builder.build());
    }

    public void send(CommandSender to, String key, String... pairs) {
        to.sendMessage(get(key, pairs));
    }
}
