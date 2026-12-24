package dev.kizuna.meridian.timeline.fabric;

import dev.kizuna.meridian.timeline.server.Stage;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;

/** 测试用的场面：谁被找上门、是哪一件，只记下来。 */
public final class TimelineTestScenes implements ModInitializer {
    static final Map<UUID, Long> THANKED = new HashMap<>();

    @Override
    public void onInitialize() {
        Timeline.scene("meridian_timeline_test:thanks", (server, player, id, plan) -> {
            THANKED.put(player.getUUID(), id);
            return Stage.Answer.TAKEN;
        });
    }
}
