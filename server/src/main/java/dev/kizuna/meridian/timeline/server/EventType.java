package dev.kizuna.meridian.timeline.server;

import com.google.gson.JsonElement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 日程上一种事的登记（{@code data/<仓>/meridian_timeline/event/*.json}）。
 *
 * @param scene  到点交给谁演，代码里登记；只改一处地方的样子时为空
 * @param sets   到点以后这处地方变成什么样，持续 lasts 日；没有为空
 * @param radius sets 管多大一圈，格
 * @param lasts  到点以后多少日内还能发生
 * @param deaths 这件事里会不会有玩家以外的人死
 * @param hint   发生以前旁人可能怎么提起，语言键；没有为空
 */
public record EventType(String id, Scope scope, String scene, String sets, int radius, Tone tone, List<Start> starts,
                        List<Change> changes, int lasts, Missed missed, String swapTo, boolean deaths, String hint) {
    static final int MAX_DAYS = 1_000;
    private static final int MAX_RADIUS = 4_096;
    private static final int DEFAULT_RADIUS = 256;
    private static final int ALWAYS = 100;
    private static final Set<String> KEYS = Set.of("scope", "scene", "sets", "radius", "tone", "starts", "changed_by",
            "lasts", "missed", "swap_to", "deaths", "hint");
    private static final Set<String> START_KEYS = Set.of("deed", "after", "cast", "when", "chance");
    private static final Set<String> CHANGE_KEYS = Set.of("deed", "kind", "same", "do", "days", "swap_to");

    /** 冲着一名玩家、冲着一处地方。 */
    public enum Scope { PERSON, PLACE }

    public enum Tone { HOSTILE, KIND, PLAIN }

    /** 过期了怎么办：算了、照样发生只是没赶上、换成另一件。 */
    public enum Missed { DROP, HAPPEN, SWAP }

    /** 谁来：当事人、他的亲友、不指名。 */
    public enum Cast { TARGET, KIN, ANYONE }

    /** 做完就算，还是等外人知道了才算。 */
    public enum When { DONE, KNOWN }

    /** 要和日程上的哪一栏对得上才改它。 */
    public enum Same { TARGET, PLACE, ACTOR }

    public enum Act { CANCEL, DELAY, HASTEN, RECAST, SWAP }

    public record Start(String deed, Fields.Days after, Cast cast, When when, int chance) { }

    /** deed 和 kind 恰好写一个。 */
    public record Change(String deed, DeedType.Kind kind, Same same, Act act, int days, String swapTo) { }

    static EventType parse(String id, JsonElement json) {
        Fields fields = Fields.of("日程 " + id, json).allow(KEYS);
        var starts = new ArrayList<Start>();
        fields.list("starts").forEach(entry -> starts.add(start(entry)));
        var changes = new ArrayList<Change>();
        fields.list("changed_by").forEach(entry -> changes.add(change(entry)));
        var event = new EventType(id, fields.choice("scope", Scope.class), fields.text("scene", ""),
                fields.text("sets", ""), fields.whole("radius", 1, MAX_RADIUS, DEFAULT_RADIUS),
                fields.choice("tone", Tone.class), List.copyOf(starts), List.copyOf(changes),
                fields.whole("lasts", 1, MAX_DAYS), fields.choice("missed", Missed.class, Missed.DROP),
                fields.text("swap_to", ""), fields.flag("deaths", false), fields.text("hint", ""));
        event.check(fields);
        return event;
    }

    private void check(Fields fields) {
        if (scene.isEmpty() && sets.isEmpty()) {
            throw fields.invalid("scene 和 sets 至少写一个");
        }
        if (scope == Scope.PERSON && !sets.isEmpty()) {
            throw fields.invalid("冲着人的事不能写 sets");
        }
        if ((missed == Missed.SWAP) == swapTo.isEmpty()) {
            throw fields.invalid("missed 写 swap 时要写 swap_to，别的时候不写");
        }
    }

    private static Start start(Fields fields) {
        fields.allow(START_KEYS);
        return new Start(fields.text("deed"), fields.days("after", MAX_DAYS),
                fields.choice("cast", Cast.class, Cast.ANYONE), fields.choice("when", When.class, When.DONE),
                fields.whole("chance", 1, ALWAYS, ALWAYS));
    }

    private static Change change(Fields fields) {
        fields.allow(CHANGE_KEYS);
        if (fields.has("deed") == fields.has("kind")) {
            throw fields.invalid("deed 和 kind 恰好写一个");
        }
        Act act = fields.choice("do", Act.class);
        boolean moves = act == Act.DELAY || act == Act.HASTEN;
        if (moves != fields.has("days")) {
            throw fields.invalid("只有 delay 和 hasten 要写 days");
        }
        if ((act == Act.SWAP) != fields.has("swap_to")) {
            throw fields.invalid("只有 swap 要写 swap_to");
        }
        DeedType.Kind kind = fields.has("kind") ? fields.choice("kind", DeedType.Kind.class) : null;
        return new Change(fields.text("deed", ""), kind, fields.choice("same", Same.class), act,
                fields.whole("days", 1, MAX_DAYS, 0), fields.text("swap_to", ""));
    }
}
