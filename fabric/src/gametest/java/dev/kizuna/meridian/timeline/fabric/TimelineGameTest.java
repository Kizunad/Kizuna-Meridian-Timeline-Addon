package dev.kizuna.meridian.timeline.fabric;

import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Deed;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Place;
import dev.kizuna.meridian.timeline.server.Book;
import dev.kizuna.meridian.timeline.server.Clock;
import dev.kizuna.meridian.timeline.server.Report;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;

/** 游戏里的整条链：数据包登记读得进、到点交给场面、地方的样子会变会过去、存档编解码、坏档不被盖掉。 */
public final class TimelineGameTest {
    private static final String HELPED = "meridian_timeline_test:helped";
    private static final String SLAIN = "meridian_timeline_test:slain";
    private static final String QUIET = "meridian_timeline_test:quiet";
    private static final String ADVANCE = "meridian_timeline_test:advance";
    private static final int TIMEOUT = 200;
    private static final int LOOKED = 45;

    @GameTest(maxTicks = TIMEOUT)
    public void aDeedBringsSomeoneToThePlayerTwoOnlineDaysLater(GameTestHelper context) {
        MinecraftServer server = context.getLevel().getServer();
        ServerPlayer player = context.makeMockServerPlayerInLevel();
        String key = help(context, player, "friend");
        context.runAfterDelay(LOOKED, () -> {
            context.assertTrue(!TimelineTestScenes.THANKED.containsKey(player.getUUID()), "没到日子就来了");
            player.awardStat(Stats.PLAY_TIME, (int) (2 * Clock.DAY));
        });
        context.runAfterDelay(2 * LOOKED, () -> {
            Long id = TimelineTestScenes.THANKED.get(player.getUUID());
            context.assertTrue(id != null, "过了两个在线日没有来");
            context.assertTrue(Timeline.planOf(server, "meridian_timeline_test:thanks", key) == id, "编号对不上");
            context.assertTrue(Timeline.finish(server, id, null), "收场没认");
            context.assertTrue(Timeline.happenedTo(server, player.getUUID()).size() == 1, "发生过的事没记下");
            context.succeed();
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void killingTheFriendMeansNobodyComes(GameTestHelper context) {
        ServerPlayer player = context.makeMockServerPlayerInLevel();
        String friend = UUID.randomUUID().toString();
        help(context, player, friend);
        report(context, player, SLAIN, friend);
        player.awardStat(Stats.PLAY_TIME, (int) (2 * Clock.DAY));
        context.runAfterDelay(LOOKED, () -> {
            context.assertTrue(!TimelineTestScenes.THANKED.containsKey(player.getUUID()), "人死了还来道谢");
            context.succeed();
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = ADVANCE)
    public void aPlaceChangesAndChangesBack(GameTestHelper context) {
        MinecraftServer server = context.getLevel().getServer();
        ServerPlayer player = context.makeMockServerPlayerInLevel();
        Place here = here(context);
        Place far = here.toBuilder().setX(here.getX() + 65).build();
        report(context, player, SLAIN, "");
        context.assertTrue(!Timeline.is(server, QUIET, here), "还没到日子就清静了");
        Timeline.book(server).advance(3 * Clock.DAY);
        context.runAfterDelay(LOOKED, () -> {
            context.assertTrue(Timeline.is(server, QUIET, here), "到了日子没有清静");
            context.assertTrue(!Timeline.is(server, QUIET, far), "圈外也清静了");
            Timeline.book(server).advance(10 * Clock.DAY);
            context.assertTrue(!Timeline.is(server, QUIET, here), "过了十日还清静");
            context.succeed();
        });
    }

    /** 出世只记一次；过几天附近的人说起，远处的不说；易主另记一笔，写着从谁手里来的。 */
    @GameTest(maxTicks = TIMEOUT, environment = ADVANCE)
    public void aFindIsRecordedOnceAndTalkedAboutNearby(GameTestHelper context) {
        MinecraftServer server = context.getLevel().getServer();
        ServerPlayer finder = context.makeMockServerPlayerInLevel();
        ServerPlayer next = context.makeMockServerPlayerInLevel();
        BlockPos where = context.absolutePos(BlockPos.ZERO);
        // 每回换个编号，留着的旧世界里也不会撞。
        Identifier relic = Identifier.parse("meridian_timeline_test:relic_" + UUID.randomUUID());
        context.assertTrue(Finds.emerged(finder, relic, where, ""), "出世没记上");
        context.assertTrue(!Finds.emerged(next, relic, where, ""), "同一件出世了两回");
        context.assertTrue(Finds.passed(next, relic, where, finder.getStringUUID()), "易主没记上");
        var passed = Timeline.deedsOf(server, next.getUUID());
        context.assertTrue(passed.size() == 1 && passed.getFirst().getTarget().equals(finder.getStringUUID())
                && passed.getFirst().getDetailsOrThrow(Finds.ITEM).equals(relic.toString()), "易主记成 " + passed);
        context.assertTrue(told(context, relic, where).isEmpty(), "当天就有人说起");
        Timeline.book(server).advance(4 * Clock.DAY);
        var lines = told(context, relic, where);
        context.assertTrue(lines.equals(List.of(Finds.PASSED_KEY, Finds.EMERGED_KEY)), "附近说的是 " + lines);
        context.assertTrue(told(context, relic, where.offset(1025, 0, 0)).isEmpty(), "圈外也说起");
        context.succeed();
    }

    /** 十四把神兵出世、易主各有自己的一句。 */
    @GameTest
    public void everyDivineArmHasItsOwnLines(GameTestHelper context) {
        for (String arm : List.of("falling_star", "baleful_star", "flowing_ember_yi", "spring_mirror", "cloud_prop",
                "living_bough", "prairie_fire", "tide_bone", "cold_halberd", "heat_halberd", "frost_letter",
                "waking_thunder", "spine_whip", "swaying_light")) {
            var deed = Deed.newBuilder().putDetails(Finds.ITEM, "meridian_forge:" + arm).build();
            for (String tell : List.of(Finds.EMERGED_KEY, Finds.PASSED_KEY)) {
                context.assertTrue(key(Finds.saying(tell, deed)).equals(tell + ".meridian_forge." + arm),
                        arm + " 没有自己的一句：" + tell);
            }
        }
        context.succeed();
    }

    /** 这一处的人说起这件东西的话。 */
    private static List<String> told(GameTestHelper context, Identifier item, BlockPos where) {
        return Timeline.talkAt(context.getLevel(), where, Integer.MAX_VALUE).stream()
                .filter(deed -> deed.getDetailsOrDefault(Finds.ITEM, "").equals(item.toString()))
                .map(deed -> key(Timeline.saying(context.getLevel().getServer(), deed).orElseThrow())).toList();
    }

    private static String key(Component line) {
        return ((TranslatableContents) line.getContents()).getKey();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void theLedgerSurvivesTheSaveCodec(GameTestHelper context) {
        MinecraftServer server = context.getLevel().getServer();
        String key = help(context, context.makeMockServerPlayerInLevel(), "friend");
        TimelineLedger ledger = TimelineLedger.get(server);
        var saved = TimelineLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow();
        TimelineLedger read = TimelineLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
        context.assertTrue(read.book(server).ledger().equals(ledger.book(server).ledger()), "读回来的和存的不一样");
        context.assertTrue(read.book(server).deed(key) != null, "这一笔没存下");
        context.succeed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void aBrokenLedgerIsSealedAndWrittenBackAsItWas(GameTestHelper context) {
        byte[] broken = {1, 2, 3};
        var tag = new CompoundTag();
        tag.put("ledger", NbtOps.INSTANCE.createByteList(ByteBuffer.wrap(broken)));
        TimelineLedger read = TimelineLedger.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        context.assertTrue(read.sealed(), "坏档没有封存");
        try {
            Book book = read.book(context.getLevel().getServer());
            context.fail("坏档照样给了账本：" + book);
        } catch (IllegalStateException refused) {
            context.assertTrue(TimelineLedger.CODEC.encodeStart(NbtOps.INSTANCE, read).getOrThrow().equals(tag),
                    "坏档的字节被改写了");
            context.succeed();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void theDebugCommandsRun(GameTestHelper context) {
        MinecraftServer server = context.getLevel().getServer();
        help(context, context.makeMockServerPlayerInLevel(), "friend");
        var source = server.createCommandSourceStack().withSuppressedOutput();
        try {
            int plans = server.getCommands().getDispatcher().execute("meridian debug timeline plans", source);
            context.assertTrue(plans > 0, "没有列出排着的事");
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException broken) {
            context.fail("指令跑不了：" + broken.getMessage());
        }
        context.succeed();
    }

    private static Place here(GameTestHelper context) {
        return Timeline.place(context.getLevel(), context.absolutePos(BlockPos.ZERO), "");
    }

    private static String help(GameTestHelper context, ServerPlayer player, String target) {
        return report(context, player, HELPED, target);
    }

    private static String report(GameTestHelper context, ServerPlayer player, String type, String target) {
        String key = "test/" + UUID.randomUUID() + "/" + type;
        boolean fresh = Timeline.record(context.getLevel().getServer(),
                Report.of(key, type, player.getStringUUID(), target, here(context)));
        context.assertTrue(fresh, "这一笔没记上");
        return key;
    }
}
