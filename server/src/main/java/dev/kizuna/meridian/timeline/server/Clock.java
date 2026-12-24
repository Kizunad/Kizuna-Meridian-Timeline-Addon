package dev.kizuna.meridian.timeline.server;

import java.util.OptionalLong;

/** 两种钟：世界刻，和每名玩家自己的在线刻。都不受睡觉影响。 */
public interface Clock {
    long DAY = 24_000;

    long world();

    /** 这名玩家的在线刻；人不在线为空。 */
    OptionalLong online(String player);
}
