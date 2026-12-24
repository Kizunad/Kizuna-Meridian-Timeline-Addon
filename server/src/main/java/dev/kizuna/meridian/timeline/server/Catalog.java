package dev.kizuna.meridian.timeline.server;

import com.google.gson.JsonElement;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** 全部登记和两张索引：一种事迹引出哪些事、改动哪些事。记一笔事迹时只看索引里那几件，不扫全表。 */
public final class Catalog {
    /** 一件事里的一条引子。 */
    record Opening(EventType event, EventType.Start start) { }

    /** 一件事里的一条改法。 */
    record Turn(EventType event, EventType.Change change) { }

    private final Map<String, DeedType> deeds;
    private final Map<String, EventType> events;
    private final Map<String, List<Opening>> openings = new HashMap<>();
    private final Map<String, List<Turn>> turnsByDeed = new HashMap<>();
    private final Map<DeedType.Kind, List<Turn>> turnsByKind = new EnumMap<>(DeedType.Kind.class);

    private Catalog(Map<String, DeedType> deeds, Map<String, EventType> events) {
        this.deeds = deeds;
        this.events = events;
        for (EventType event : events.values()) {
            event.starts().forEach(start -> openings.computeIfAbsent(start.deed(), id -> new ArrayList<>())
                    .add(new Opening(event, start)));
            event.changes().forEach(change -> index(new Turn(event, change)));
        }
    }

    public static Catalog empty() {
        return new Catalog(Map.of(), Map.of());
    }

    /** 解析并互相核对；scenes 是代码里登记过的场面。写错的直接失败，报错里带文件和栏名。 */
    public static Catalog of(Map<String, JsonElement> deedFiles, Map<String, JsonElement> eventFiles,
                             Set<String> scenes) {
        var deeds = new TreeMap<String, DeedType>();
        deedFiles.forEach((id, json) -> deeds.put(id, DeedType.parse(id, json)));
        var events = new TreeMap<String, EventType>();
        eventFiles.forEach((id, json) -> events.put(id, EventType.parse(id, json)));
        events.values().forEach(event -> check(event, deeds, events, scenes));
        return new Catalog(deeds, events);
    }

    private static void check(EventType event, Map<String, DeedType> deeds, Map<String, EventType> events,
                              Set<String> scenes) {
        String source = "日程 " + event.id() + "：";
        if (!event.scene().isEmpty() && !scenes.contains(event.scene())) {
            throw new IllegalArgumentException(source + "没有登记过场面 " + event.scene());
        }
        event.starts().forEach(start -> requireDeed(source, start.deed(), deeds));
        for (EventType.Change change : event.changes()) {
            if (change.kind() == null) {
                requireDeed(source, change.deed(), deeds);
            }
            if (change.act() == EventType.Act.SWAP) {
                requireSwap(event, change.swapTo(), events);
            }
        }
        var seen = new HashSet<String>();
        for (EventType next = event; next.missed() == EventType.Missed.SWAP; next = events.get(next.swapTo())) {
            requireSwap(next, next.swapTo(), events);
            if (!seen.add(next.id())) {
                throw new IllegalArgumentException(source + "过期换来换去又换回了自己");
            }
        }
    }

    private static void requireDeed(String source, String deed, Map<String, DeedType> deeds) {
        if (!deeds.containsKey(deed)) {
            throw new IllegalArgumentException(source + "没有登记过事迹 " + deed);
        }
    }

    private static void requireSwap(EventType event, String other, Map<String, EventType> events) {
        // 换过去的那件沿用这件的人、地方和日子，两件冲着的东西要一样。
        EventType target = events.get(other);
        if (target == null || target.scope() != event.scope()) {
            throw new IllegalArgumentException("日程 " + event.id() + "：换不成 " + other + "，没登记过或 scope 不同");
        }
    }

    private void index(Turn turn) {
        if (turn.change().kind() == null) {
            turnsByDeed.computeIfAbsent(turn.change().deed(), id -> new ArrayList<>()).add(turn);
        } else {
            turnsByKind.computeIfAbsent(turn.change().kind(), kind -> new ArrayList<>()).add(turn);
        }
    }

    public Optional<DeedType> deed(String id) {
        return Optional.ofNullable(deeds.get(id));
    }

    public Optional<EventType> event(String id) {
        return Optional.ofNullable(events.get(id));
    }

    public Set<String> deedIds() {
        return deeds.keySet();
    }

    public Set<String> eventIds() {
        return events.keySet();
    }

    List<Opening> openings(DeedType deed) {
        return openings.getOrDefault(deed.id(), List.of());
    }

    List<Turn> turns(DeedType deed) {
        var turns = new ArrayList<>(turnsByDeed.getOrDefault(deed.id(), List.of()));
        turns.addAll(turnsByKind.getOrDefault(deed.kind(), List.of()));
        return turns;
    }
}
