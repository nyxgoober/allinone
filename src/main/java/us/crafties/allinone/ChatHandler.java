package us.crafties.allinone;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerLoginConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

public final class ChatHandler {
    /** Rank prefixes are applied as vanilla team prefixes, so chat stays signed and reportable. */
    private static final String TEAM_PREFIX = "aio_";

    private ChatHandler() {}

    public static void register() {
        // Ban check before the player is spawned, so banned accounts never "briefly join".
        ServerLoginConnectionEvents.QUERY_START.register((listener, server, sender, sync) -> {
            String name = listener.getUserName();
            if (name == null || AllinoneMod.moderation() == null) return;
            UUID id = null;
            try {
                id = server.services().nameToIdCache().get(name).map(NameAndId::id).orElse(null);
            } catch (RuntimeException ignored) {
                // profile cache is best-effort; INIT will check again with the real profile
            }
            if (id == null) return;
            ModerationManager.Entry ban = AllinoneMod.moderation().activeBan(id);
            if (ban != null) {
                listener.disconnect(Lang.text("ban.kick", null, "details", ModerationManager.describe(ban)));
            }
        });

        ServerPlayConnectionEvents.INIT.register((handler, server) -> {
            if (AllinoneMod.moderation() == null || AllinoneMod.teleports() == null) return;
            ServerPlayer player = handler.getPlayer();
            UUID id = player.getUUID();
            String name = Compat.name(player);
            AllinoneMod.teleports().seen(id, name);
            AllinoneMod.moderation().rename(id, name);
            String ip = player.getIpAddress();
            AllinoneMod.moderation().seenIp(id, ip);
            ModerationManager.Entry ban = AllinoneMod.moderation().activeBan(id);
            if (ban == null && ip != null) {
                ban = AllinoneMod.moderation().activeIpBan(ip);
            }
            if (ban != null) {
                handler.disconnect(Lang.text("ban.kick", null, "details", ModerationManager.describe(ban)));
            }
        });

        // Mute enforcement only. Everything else is left to vanilla chat to preserve signed
        // messages, chat reporting, client block lists and Discord bridge compatibility.
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, sender, params) ->
                !blockMuted(sender));

        ServerMessageEvents.ALLOW_COMMAND_MESSAGE.register((message, source, params) -> {
            ServerPlayer player = source.getPlayer();
            return player == null || !blockMuted(player);
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            updateTeam(handler.getPlayer());
        });
    }

    private static boolean blockMuted(ServerPlayer sender) {
        ModerationManager.Entry mute = AllinoneMod.moderation().activeMute(sender.getUUID());
        if (mute == null) return false;
        sender.sendSystemMessage(Lang.prefixed("mute.chat_blocked", ChatFormatting.RED,
                "details", ModerationManager.describe(mute)));
        return true;
    }

    // ---- rank prefix through vanilla teams ----

    public static void updateTeam(ServerPlayer player) {
        MinecraftServer server = AllinoneMod.server();
        if (server == null || AllinoneMod.ranks() == null) return;
        Scoreboard board = server.getScoreboard();
        String name = Compat.name(player);
        String rankName = AllinoneMod.ranks().rankName(player.getUUID());
        // Team names are limited to 16 characters in vanilla; rank names are not.
        String target = TEAM_PREFIX + Integer.toHexString(rankName.hashCode());
        for (PlayerTeam team : List.copyOf(board.getPlayerTeams())) {
            if (team.getName().startsWith(TEAM_PREFIX) && !team.getName().equals(target)
                    && team.getPlayers().contains(name)) {
                board.removePlayerFromTeam(name, team);
            }
        }
        PlayerTeam team = board.getPlayerTeam(target);
        if (team == null) {
            team = board.addPlayerTeam(target);
            team.setDisplayName(Component.literal(rankName));
        }
        team.setPlayerPrefix(AllinoneMod.ranks().prefix(player.getUUID()));
        if (!team.getPlayers().contains(name)) {
            board.addPlayerToTeam(name, team);
        }
    }

    public static void refreshTeams() {
        MinecraftServer server = AllinoneMod.server();
        // No player list yet during SERVER_STARTING; JOIN applies teams as players connect.
        if (server == null || server.getPlayerList() == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            updateTeam(player);
        }
    }

    /** Removes our teams so a closed singleplayer world does not keep stale scoreboard entries. */
    public static void clearTeams() {
        MinecraftServer server = AllinoneMod.server();
        if (server == null) return;
        Scoreboard board = server.getScoreboard();
        for (PlayerTeam team : List.copyOf(board.getPlayerTeams())) {
            if (team.getName().startsWith(TEAM_PREFIX)) {
                board.removePlayerTeam(team);
            }
        }
    }
}
