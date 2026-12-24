package dev.kizuna.meridian.timeline.fabric;

import dev.kizuna.meridian.timeline.server.Book;
import dev.kizuna.meridian.timeline.server.TimelineSettings;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.LoggerFactory;

/** 服务端接线：配置、数据包登记、每秒看一眼到没到点、调试指令。 */
public final class TimelineFabric implements ModInitializer {
    private static final int LOOK_TICKS = 20;
    private static TimelineSettings settings;

    @Override
    public void onInitialize() {
        settings = TimelineSettings.load(FabricLoader.getInstance().getConfigDir().resolve(TimelineSettings.FILE));
        TimelineCommands.register();
        // 场面都在各仓初始化时登记，到开服这一刻已经齐了，这时才核对得了。
        ServerLifecycleEvents.SERVER_STARTED.register(server -> use(server));
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (success) {
                reload(server);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> left(server, handler.player));
        ServerTickEvents.END_SERVER_TICK.register(TimelineFabric::tick);
    }

    static TimelineSettings settings() {
        return settings;
    }

    private static void use(MinecraftServer server) {
        TimelineDefinitions.load(server.getResourceManager());
        Timeline.book(server).use(TimelineDefinitions.catalog());
    }

    private static void reload(MinecraftServer server) {
        // 开服时写错直接停；玩着的时候 /reload 写错，记日志、照旧用原来那套，不把世界弄停。
        try {
            use(server);
        } catch (IllegalArgumentException broken) {
            LoggerFactory.getLogger("meridian_timeline").error("时间线登记有错，仍用原来那套", broken);
        }
    }

    private static void left(MinecraftServer server, ServerPlayer player) {
        String id = player.getStringUUID();
        Timeline.clock(server).online(id).ifPresent(now -> Timeline.book(server).left(id, now));
    }

    private static void tick(MinecraftServer server) {
        Book book = Timeline.book(server);
        if (server.getTickCount() % LOOK_TICKS == 0) {
            var online = server.getPlayerList().getPlayers().stream().map(ServerPlayer::getStringUUID).toList();
            book.tick(Timeline.clock(server), online, Timeline.stage(server));
        }
        if (book.takeDirty()) {
            TimelineLedger.get(server).setDirty();
        }
    }
}
