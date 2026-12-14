package us.crafties.allinone.command;

import com.mojang.brigadier.suggestion.SuggestionProvider;
import us.crafties.allinone.AllinoneMod;
import us.crafties.allinone.Compat;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;

/** Resolves players by name or UUID, online or offline, for moderation and rank commands. */
final class Targets {
    record Target(UUID id, String name, ServerPlayer online) {}

    /** Suggestions include everyone we know, including offline players and punished names. */
    static final SuggestionProvider<CommandSourceStack> NAMES = (ctx, builder) -> {
        Set<String> names = new LinkedHashSet<>();
        MinecraftServer server = AllinoneMod.server();
        if (server != null) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                names.add(Compat.name(player));
            }
        }
        if (AllinoneMod.teleports() != null) names.addAll(AllinoneMod.teleports().knownNames());
        if (AllinoneMod.moderation() != null) {
            names.addAll(AllinoneMod.moderation().mutedNames());
            names.addAll(AllinoneMod.moderation().bannedNames());
            names.addAll(AllinoneMod.moderation().bannedIps());
        }
        names.remove(null);
        return SharedSuggestionProvider.suggest(names, builder);
    };

    private Targets() {}

    static Target resolve(CommandSourceStack src, String raw) {
        String input = raw.trim();
        if (input.startsWith("@")) input = input.substring(1);
        if (input.isEmpty()) return null;
        MinecraftServer server = AllinoneMod.server();
        if (server == null) return null;

        // UUIDs always work, even for players who never joined this server.
        try {
            UUID id = UUID.fromString(input);
            ServerPlayer online = server.getPlayerList().getPlayer(id);
            return new Target(id, online != null ? Compat.name(online) : input, online);
        } catch (IllegalArgumentException ignored) {
            // not a UUID, try a name
        }

        String lower = input.toLowerCase(Locale.ROOT);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (Compat.name(player).equalsIgnoreCase(input)) {
                return new Target(player.getUUID(), Compat.name(player), player);
            }
        }
        UUID known = AllinoneMod.teleports() != null ? AllinoneMod.teleports().uuidOf(input) : null;
        if (known != null) {
            return new Target(known, AllinoneMod.teleports().nameOf(known),
                    server.getPlayerList().getPlayer(known));
        }
        // The profile cache covers offline players who joined before name-history tracking existed.
        try {
            Optional<NameAndId> cached = server.services().nameToIdCache().get(input);
            if (cached.isPresent()) {
                NameAndId user = cached.get();
                return new Target(user.id(), user.name(), server.getPlayerList().getPlayer(user.id()));
            }
        } catch (RuntimeException ignored) {
            // offline lookup is best-effort
        }
        return null;
    }
}
