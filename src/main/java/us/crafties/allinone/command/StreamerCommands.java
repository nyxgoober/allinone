package us.crafties.allinone.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import us.crafties.allinone.AllinoneMod;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;

public final class StreamerCommands {
    private StreamerCommands() {}

    /** /streamer [on|off]: available to every player (no rank permission needed). */
    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("streamer")
                .requires(src -> Cmd.enabled("streamer") && !Cmd.isConsole(src))
                .executes(c -> set(c.getSource(), null))
                .then(Commands.literal("on").executes(c -> set(c.getSource(), true)))
                .then(Commands.literal("off").executes(c -> set(c.getSource(), false))));
    }

    private static int set(CommandSourceStack src, Boolean value) throws CommandSyntaxException {
        ServerPlayer player = src.getPlayerOrException();
        boolean now = value != null ? value : !AllinoneMod.streamer().isOn(player.getUUID());
        AllinoneMod.streamer().set(player.getUUID(), now);
        return Msg.ok(src, now ? "streamer.on" : "streamer.off");
    }
}
