package dev.kizuna.meridian.timeline.fabric;

import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Deed;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Happening;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Person;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Place;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Plan;
import dev.kizuna.meridian.timeline.server.Book;
import dev.kizuna.meridian.timeline.server.Clock;
import dev.kizuna.meridian.timeline.server.EventType;
import dev.kizuna.meridian.timeline.server.Report;
import dev.kizuna.meridian.timeline.server.Stage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;

/**
 * 给各仓的入口：报一件事、登记到点谁来演、报收场、查眼下的样子。只在服务端主线程调。
 * 时间线自己不放人也不改方块，到点只把编号交给登记过的场面。
 */
public final class Timeline {
    /** 到点怎么演。 */
    public interface Scene {
        /**
         * 演这一件。player 是冲着的那名玩家（一定在线）；冲着地方的事为空。
         * 接下的（{@link Stage.Answer#TAKEN}）演完要调 {@link Timeline#finish}，没演成调 {@link Timeline#handBack}。
         */
        Stage.Answer play(MinecraftServer server, ServerPlayer player, long id, Plan plan);

        /** 接下以后又不用演了。 */
        default void withdraw(MinecraftServer server, long id, Plan plan) { }
    }

    private static final int COMPANION_RANGE = 48;
    private static final Map<String, Scene> SCENES = new HashMap<>();
    private static Function<ServerPlayer, OptionalLong> onlineClock =
            player -> OptionalLong.of(player.getStats().getValue(Stats.CUSTOM.get(Stats.PLAY_TIME)));
    private static boolean clockChosen;

    private Timeline() { }

    // ── 初始化时登记 ──

    /** 登记一种场面，日程登记里的 scene 写这个键；撞键直接失败。 */
    public static void scene(String key, Scene scene) {
        if (SCENES.putIfAbsent(key, scene) != null) {
            throw new IllegalStateException("时间线场面撞键：" + key);
        }
    }

    /** 冲着人的日子按哪个在线刻算，由剧情在初始化时接上，和路上来人、访客用同一个钟；没载入时给空。只能接一次。 */
    public static void onlineClock(Function<ServerPlayer, OptionalLong> clock) {
        if (clockChosen) {
            throw new IllegalStateException("在线刻已经接过了");
        }
        onlineClock = clock;
        clockChosen = true;
    }

    static Set<String> scenes() {
        return Set.copyOf(SCENES.keySet());
    }

    // ── 报事 ──

    /** 记一件事，当场改掉后面要发生的；关掉了、或这个编号记过，返回 false。 */
    public static boolean record(MinecraftServer server, Report report) {
        return book(server).record(report, clock(server), stage(server));
    }

    /** 旧档抄来的老账：只记下，没有后果。 */
    public static boolean remember(MinecraftServer server, Report report) {
        return book(server).remember(report, clock(server));
    }

    /** 只做一回的事（例如抄旧档）：头一次问返回 true 并记进存档，以后都是 false。 */
    public static boolean once(MinecraftServer server, String key) {
        return book(server).once(key);
    }

    /** 登记过这种事迹没有。 */
    public static boolean knows(MinecraftServer server, String type) {
        return book(server).knows(type);
    }

    /** 一件没人知道的事传开了。 */
    public static boolean told(MinecraftServer server, String key) {
        return book(server).told(key, clock(server));
    }

    /** 一件事赔过、谈妥了。 */
    public static boolean settle(MinecraftServer server, String key) {
        return book(server).settle(key);
    }

    /** 给要再出现的人建一份小传。 */
    public static void meet(MinecraftServer server, String id, Person person) {
        book(server).meet(id, person);
    }

    /** 他死了：归他本人来的事都取消。 */
    public static void died(MinecraftServer server, String id) {
        book(server).died(id, stage(server));
    }

    // ── 收场 ──

    /** 接下的那件演完了；收场本身有后果就带上 outcome，没有传 null。 */
    public static boolean finish(MinecraftServer server, long id, Report outcome) {
        return book(server).finish(id, outcome, clock(server), stage(server));
    }

    /** 没演成，过一会儿再来。 */
    public static boolean handBack(MinecraftServer server, long id) {
        return book(server).handBack(id, clock(server));
    }

    /** 某种事里由这笔事迹引出的那一件的编号；没有为 0。场面只记得事迹编号时用。 */
    public static long planOf(MinecraftServer server, String event, String cause) {
        return book(server).planOf(event, cause);
    }

    // ── 查 ──

    /** 这处地方眼下是不是这个样子（日程登记里的 sets）。 */
    public static boolean is(MinecraftServer server, String condition, Place place) {
        return book(server).is(condition, place, clock(server).world());
    }

    /** 人们眼下还在说的事，不论在哪儿，新的在前。 */
    public static List<Deed> talk(MinecraftServer server, int limit) {
        return book(server).talk(clock(server).world(), limit);
    }

    /** 这一处的人眼下还在说的事，新的在前。 */
    public static List<Deed> talkAt(ServerLevel level, BlockPos where, int limit) {
        MinecraftServer server = level.getServer();
        return book(server).talkAt(place(level, where, ""), clock(server).world(), limit);
    }

    /** 说起这件事的那句话；没人说起为空。寻得的事每件东西有自己的一句，见 {@link Finds}。 */
    public static Optional<Component> saying(MinecraftServer server, Deed deed) {
        String tell = book(server).tell(deed);
        return tell.isEmpty() ? Optional.empty() : Optional.of(Finds.saying(tell, deed));
    }

    /** 这么多日之内快要冲着他来的事，早的在前。 */
    public static List<Plan> coming(ServerPlayer player, int days) {
        MinecraftServer server = player.level().getServer();
        return book(server).coming(player.getStringUUID(), days * Clock.DAY, clock(server));
    }

    /** 他做过的事，旧的在前；江湖纪事用。 */
    public static List<Deed> deedsOf(MinecraftServer server, UUID player) {
        return book(server).deedsOf(player.toString());
    }

    /** 冲着他来过的事，旧的在前；江湖纪事用。 */
    public static List<Happening> happenedTo(MinecraftServer server, UUID player) {
        return book(server).happenedTo(player.toString());
    }

    /** 时间线的世界刻：累计 tick 加调试偏移。 */
    public static long now(MinecraftServer server) {
        return clock(server).world();
    }

    // ── 拼一笔事用的 ──

    public static Place place(ServerLevel level, BlockPos pos, String settlement) {
        return Place.newBuilder().setDimension(level.dimension().identifier().toString()).setX(pos.getX())
                .setY(pos.getY()).setZ(pos.getZ()).setSettlement(settlement).build();
    }

    /** 当时在他身边的别的玩家。 */
    public static List<String> companions(ServerPlayer player) {
        return player.level().players().stream()
                .filter(other -> other != player && !other.isSpectator()
                        && other.distanceToSqr(player) <= COMPANION_RANGE * COMPANION_RANGE)
                .map(ServerPlayer::getStringUUID).toList();
    }

    // ── 本仓自己用 ──

    static Book book(MinecraftServer server) {
        return TimelineLedger.get(server).book(server);
    }

    static Clock clock(MinecraftServer server) {
        long world = server.overworld().getGameTime() + book(server).debugOffset();
        return new Clock() {
            @Override
            public long world() {
                return world;
            }

            @Override
            public OptionalLong online(String player) {
                ServerPlayer found = find(server, player);
                return found == null ? OptionalLong.empty() : onlineClock.apply(found);
            }
        };
    }

    static Stage stage(MinecraftServer server) {
        return new Stage() {
            @Override
            public Answer play(EventType event, long id, Plan plan) {
                return SCENES.get(event.scene()).play(server, find(server, plan.getActor()), id, plan);
            }

            @Override
            public void withdraw(EventType event, long id, Plan plan) {
                SCENES.get(event.scene()).withdraw(server, id, plan);
            }
        };
    }

    private static ServerPlayer find(MinecraftServer server, String player) {
        // 事迹也可以由江湖人物做，那时写的是人物键，不是 UUID。
        try {
            return server.getPlayerList().getPlayer(UUID.fromString(player));
        } catch (IllegalArgumentException notAPlayer) {
            return null;
        }
    }
}
