package dev.kizuna.meridian.timeline.fabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.kizuna.meridian.fabric.MeridianCommands;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Deed;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Plan;
import dev.kizuna.meridian.timeline.server.Clock;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * 调试指令，挂在 /meridian debug 下：
 * {@code timeline plans} 列排着的事，{@code timeline deeds <玩家>} 列他做过的事，
 * {@code timeline advance <日数>} 把世界刻往后拨（只动冲着地方的事，不动玩家的在线刻）。
 */
final class TimelineCommands {
    private static final String PREFIX = "commands.meridian_timeline.";
    private static final String DAYS = "days";
    private static final String PLAYER = "player";
    private static final int MAX_ADVANCE_DAYS = 10_000;

    private TimelineCommands() { }

    static void register() {
        MeridianCommands.register(MeridianCommands.Branch.DEBUG, "timeline", MeridianCommands.GAMEMASTER,
                (node, context) -> {
                    node.then(Commands.literal("plans").executes(TimelineCommands::plans));
                    node.then(Commands.literal("deeds").then(Commands.argument(PLAYER, EntityArgument.player())
                            .executes(TimelineCommands::deeds)));
                    node.then(Commands.literal("advance")
                            .then(Commands.argument(DAYS, IntegerArgumentType.integer(1, MAX_ADVANCE_DAYS))
                                    .executes(TimelineCommands::advance)));
                });
    }

    private static int plans(CommandContext<CommandSourceStack> command) {
        CommandSourceStack source = command.getSource();
        var plans = Timeline.book(source.getServer()).plans();
        say(source, Component.translatable(PREFIX + "plans", plans.size()));
        plans.keySet().stream().sorted().forEach(id -> {
            Plan plan = plans.get(id);
            say(source, Component.translatable(PREFIX + "plans.line", id, plan.getEvent(), plan.getActor(),
                    plan.getDue(), plan.getCause()));
        });
        return plans.size();
    }

    private static int deeds(CommandContext<CommandSourceStack> command) throws CommandSyntaxException {
        CommandSourceStack source = command.getSource();
        ServerPlayer player = EntityArgument.getPlayer(command, PLAYER);
        List<Deed> deeds = Timeline.deedsOf(source.getServer(), player.getUUID());
        say(source, Component.translatable(PREFIX + "deeds", player.getDisplayName(), deeds.size()));
        deeds.forEach(deed -> say(source, Component.translatable(PREFIX + "deeds.line", deed.getType(),
                deed.getTarget(), deed.getAt() / Clock.DAY)));
        return deeds.size();
    }

    private static int advance(CommandContext<CommandSourceStack> command) {
        CommandSourceStack source = command.getSource();
        int days = IntegerArgumentType.getInteger(command, DAYS);
        Timeline.book(source.getServer()).advance(days * Clock.DAY);
        long today = Timeline.now(source.getServer()) / Clock.DAY;
        source.sendSuccess(() -> Component.translatable(PREFIX + "advance", today), true /* broadcastToOps */);
        return 1;
    }

    private static void say(CommandSourceStack source, Component line) {
        source.sendSuccess(() -> line, false /* broadcastToOps */);
    }
}
