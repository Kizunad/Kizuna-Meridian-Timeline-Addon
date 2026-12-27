package dev.kizuna.meridian.timeline.server;

import com.google.gson.JsonElement;
import java.util.Set;

/**
 * 一种事迹的登记（{@code data/<仓>/meridian_timeline/deed/*.json}）。
 *
 * @param weight 1 到 3，管记多久、排不下时先丢谁；3 是重的，细目一直留着
 * @param covert 要不要看有没有人看见；不用看的当场就算传开
 * @param tell   别人说起这件事时用的语言键，没有就没人说起
 * @param spreads 外人知道以后再过几日才有人说起；不写就是当天
 * @param within 离出事的地方多少格以内的人才说；0 是到处都说
 */
public record DeedType(String id, Kind kind, int weight, boolean covert, String tell, Fields.Days spreads,
                       int within) {
    public static final int HEAVY = 3;
    private static final Set<String> KEYS = Set.of("kind", "weight", "covert", "tell", "spreads", "within");
    private static final Fields.Days AT_ONCE = new Fields.Days(0, 0);
    private static final int MAX_SPREAD_DAYS = 1_000;
    private static final int MAX_WITHIN = 4_096;

    /** 大类：日程可以按大类认，不必一件件列。 */
    public enum Kind {
        KILL, HURT, SAVE, SPARE, TRADE, CONTEST, KEPT, BROKEN, STEAL, NEGLECT, AMENDS,
        /** 寻得：世上只有一件的东西出世、易主。 */
        FIND,
        /** 猎获：打到了少见的野兽。和 KILL 分开，免得猎虎算进杀人的账。 */
        HUNT,
        /** 做成：炼出、打出了难得的东西。 */
        CRAFT
    }

    static DeedType parse(String id, JsonElement json) {
        Fields fields = Fields.of("事迹 " + id, json).allow(KEYS);
        if (!fields.has("tell") && (fields.has("spreads") || fields.has("within"))) {
            throw fields.invalid("没写 tell 就没人说起，spreads 和 within 用不上");
        }
        return new DeedType(id, fields.choice("kind", Kind.class), fields.whole("weight", 1, HEAVY),
                fields.flag("covert", false), fields.text("tell", ""),
                fields.has("spreads") ? fields.days("spreads", MAX_SPREAD_DAYS) : AT_ONCE,
                fields.whole("within", 1, MAX_WITHIN, 0));
    }

    boolean heavy() {
        return weight == HEAVY;
    }
}
