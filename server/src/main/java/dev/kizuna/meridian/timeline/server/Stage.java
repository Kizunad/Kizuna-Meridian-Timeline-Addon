package dev.kizuna.meridian.timeline.server;

import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Plan;

/** 到点以后演戏的那一头：游戏里接场面，单测里接假的。 */
public interface Stage {
    enum Answer {
        /** 当场演完了。 */
        DONE,
        /** 接下了，演完再报。 */
        TAKEN,
        /** 眼下不合适，过一会儿再问。 */
        LATER
    }

    Answer play(EventType event, long id, Plan plan);

    /** 接下以后又不用演了：取消、推迟、过期。 */
    void withdraw(EventType event, long id, Plan plan);
}
