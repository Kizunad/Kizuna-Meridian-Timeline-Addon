package dev.kizuna.meridian.timeline.server;

import com.google.gson.JsonElement;
import java.util.Set;

/**
 * 一种事迹的登记（{@code data/<仓>/meridian_timeline/deed/*.json}）。
 *
 * @param weight 1 到 3，管记多久、排不下时先丢谁；3 是重的，细目一直留着
 * @param covert 要不要看有没有人看见；不用看的当场就算传开
 * @param tell   别人说起这件事时用的语言键，没有就没人说起
 */
public record DeedType(String id, Kind kind, int weight, boolean covert, String tell) {
    public static final int HEAVY = 3;
    private static final Set<String> KEYS = Set.of("kind", "weight", "covert", "tell");

    /** 大类：日程可以按大类认，不必一件件列。 */
    public enum Kind {
        KILL, HURT, SAVE, SPARE, TRADE, CONTEST, KEPT, BROKEN, STEAL, NEGLECT, AMENDS
    }

    static DeedType parse(String id, JsonElement json) {
        Fields fields = Fields.of("事迹 " + id, json).allow(KEYS);
        return new DeedType(id, fields.choice("kind", Kind.class), fields.whole("weight", 1, HEAVY),
                fields.flag("covert", false), fields.text("tell", ""));
    }

    boolean heavy() {
        return weight == HEAVY;
    }
}
