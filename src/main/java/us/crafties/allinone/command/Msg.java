package us.crafties.allinone.command;

import us.crafties.allinone.Lang;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends locale messages with the server's branding prefix.
 * {@code kv} is placeholder name, value, name, value...
 */
final class Msg {
    private Msg() {}

    static int ok(CommandSourceStack src, String key, Object... kv) {
        src.sendSuccess(() -> Lang.prefixed(key, ChatFormatting.GREEN, kv), false);
        return 1;
    }

    static int fail(CommandSourceStack src, String key, Object... kv) {
        // sendFailure colors the line red; null base lets the text inherit that.
        src.sendFailure(Lang.prefixed(key, null, kv));
        return 0;
    }

    /** A follow-up line (list entries) without the prefix. */
    static int line(CommandSourceStack src, String key, Object... kv) {
        src.sendSuccess(() -> Lang.text(key, ChatFormatting.GREEN, kv), false);
        return 1;
    }

    /** Already-translated text (for example an exception message), still branded. */
    static int failText(CommandSourceStack src, String text) {
        src.sendFailure(Component.empty().append(Lang.prefix()).append(Component.literal(text)));
        return 0;
    }

    /** Already-translated text with the branding prefix (used for the console editor code). */
    static int plain(CommandSourceStack src, String text) {
        src.sendSuccess(() -> Component.empty().append(Lang.prefix())
                .append(Component.literal(text).withStyle(ChatFormatting.GREEN)), false);
        return 1;
    }

    /** A branded message to another player. */
    static void tell(ServerPlayer player, ChatFormatting color, String key, Object... kv) {
        player.sendSystemMessage(Lang.prefixed(key, color, kv));
    }
}
