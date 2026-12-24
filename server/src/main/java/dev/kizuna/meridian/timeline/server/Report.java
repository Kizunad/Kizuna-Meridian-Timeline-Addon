package dev.kizuna.meridian.timeline.server;

import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Place;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 别的仓报来的一件事。
 *
 * @param key        这件事的编号「仓/案号/行为」，同一个编号只记一次
 * @param actor      谁做的：玩家 UUID 或人物键
 * @param target     对谁：小传编号或人物键，没有为空
 * @param known      外人是不是当场就知道
 * @param companions 当时在他身边的同伴，玩家 UUID；只在配置写了连累同伴时用到
 */
public record Report(String key, String type, String actor, String target, Place place, List<String> witnesses,
                     Map<String, String> details, boolean known, List<String> companions) {
    static final int MAX_WITNESSES = 8;
    static final int MAX_DETAILS = 4;

    public Report {
        if (key.isBlank() || actor.isBlank()) {
            throw new IllegalArgumentException("事迹要有编号和做的人：" + key + "，" + actor);
        }
        Objects.requireNonNull(target);
        if (details.size() > MAX_DETAILS) {
            throw new IllegalArgumentException("附带最多 " + MAX_DETAILS + " 栏：" + key);
        }
        witnesses = List.copyOf(witnesses.subList(0, Math.min(witnesses.size(), MAX_WITNESSES)));
        details = Map.copyOf(details);
        companions = List.copyOf(companions);
    }

    public static Report of(String key, String type, String actor, String target, Place place) {
        return new Report(key, type, actor, target, place, List.of(), Map.of(), true, List.of());
    }

    /** 还没传开：等 {@link Book#told} 再算外人知道。 */
    public Report unseen() {
        return new Report(key, type, actor, target, place, witnesses, details, false, companions);
    }

    public Report seenBy(List<String> who) {
        return new Report(key, type, actor, target, place, who, details, known, companions);
    }

    public Report with(Map<String, String> more) {
        return new Report(key, type, actor, target, place, witnesses, more, known, companions);
    }

    public Report beside(List<String> who) {
        return new Report(key, type, actor, target, place, witnesses, details, known, who);
    }
}
