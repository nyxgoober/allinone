package us.crafties.allinone;

import java.util.Locale;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Every Minecraft call that tends to change between versions lives here,
 * so a version bump usually means editing this one file.
 */
public final class Compat {
    private Compat() {}

    public static ServerLevel level(ServerPlayer player) {
        return (ServerLevel) player.level();
    }

    /** Stable id for a dimension (a ResourceLocation string such as "minecraft:overworld"). */
    public static String dimensionId(ServerLevel level) {
        return level.dimension().identifier().toString();
    }

    /** The old ResourceKey.toString() format, still accepted when reading existing homes/warps. */
    public static String legacyDimensionId(ServerLevel level) {
        return level.dimension().toString();
    }

    /** Parses a Minecraft color name; null when it is not a known color. */
    public static ChatFormatting color(String name) {
        if (name == null) return null;
        try {
            ChatFormatting value = ChatFormatting.valueOf(name.toUpperCase(Locale.ROOT));
            return isColor(value) ? value : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static boolean isColor(ChatFormatting formatting) {
        return formatting != null && formatting.ordinal() < ChatFormatting.RESET.ordinal();
    }

    /** Formatting for a legacy &code character; RESET is handled by the caller. */
    public static ChatFormatting byCode(char code) {
        ChatFormatting value = ChatFormatting.getByCode(code);
        return value == ChatFormatting.RESET ? null : value;
    }

    /** Readable dimension name ("overworld", "the_nether") from the opaque id above. */
    public static String dimensionLabel(String id) {
        String s = id;
        int slash = s.lastIndexOf("/ ");
        if (slash >= 0) {
            s = s.substring(slash + 2);
        }
        s = s.replace("]", "").trim();
        return s.startsWith("minecraft:") ? s.substring("minecraft:".length()) : s;
    }

    public static ServerLevel findLevel(MinecraftServer server, String dimensionId) {
        for (ServerLevel level : server.getAllLevels()) {
            if (dimensionId(level).equals(dimensionId) || legacyDimensionId(level).equals(dimensionId)) {
                return level;
            }
        }
        return null;
    }

    public static void teleport(ServerPlayer player, ServerLevel level, double x, double y, double z, float yaw, float pitch) {
        player.teleportTo(level, x, y, z, Set.of(), yaw, pitch, true);
    }

    /** True when a player would not suffocate or fall into the void at these coordinates. */
    public static boolean isSafe(ServerLevel level, double x, double y, double z) {
        int bx = (int) Math.floor(x);
        int by = (int) Math.floor(y);
        int bz = (int) Math.floor(z);
        int minY = level.dimensionType().minY();
        if (by <= minY || by >= minY + level.dimensionType().height()) return false;
        BlockPos feet = new BlockPos(bx, by, bz);
        BlockPos above = feet.above();
        BlockPos below = feet.below();
        return level.isLoaded(feet) && level.isLoaded(below) && level.isLoaded(above)
                && !level.getBlockState(below).isAir()
                && !level.getBlockState(feet).isSuffocating(level, feet)
                && !level.getBlockState(above).isSuffocating(level, above);
    }

    /**
     * Finds a nearby safe landing spot. Returns null only if nothing within a small radius works,
     * so /back after a void death never drops the player back into the void.
     */
    public static Loc findSafe(ServerLevel level, Loc dest) {
        if (isSafe(level, dest.x, dest.y, dest.z)) return dest;
        int bx = (int) Math.floor(dest.x);
        int by = (int) Math.floor(dest.y);
        int bz = (int) Math.floor(dest.z);
        for (int radius = 1; radius <= 3; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    for (int dy = 2; dy >= -1; dy--) {
                        double x = bx + dx + 0.5;
                        double y = by + dy;
                        double z = bz + dz + 0.5;
                        if (isSafe(level, x, y, z)) {
                            Loc safe = new Loc();
                            safe.dim = dest.dim;
                            safe.x = x;
                            safe.y = y;
                            safe.z = z;
                            safe.yaw = dest.yaw;
                            safe.pitch = dest.pitch;
                            return safe;
                        }
                    }
                }
            }
        }
        return null;
    }

    public static void kick(ServerPlayer player, Component reason) {
        player.connection.disconnect(reason);
    }

    public static String name(ServerPlayer player) {
        return player.getName().getString();
    }

    /** Chat text that copies {@code text} to the clipboard when clicked. */
    public static Component copyable(String label, String text) {
        return Component.literal(label).withStyle(style -> style
                .withClickEvent(new ClickEvent.CopyToClipboard(text))
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true));
    }

    public static String chatText(PlayerChatMessage message) {
        return message.signedContent();
    }
}
