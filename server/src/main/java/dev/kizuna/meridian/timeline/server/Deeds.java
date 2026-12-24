package dev.kizuna.meridian.timeline.server;

import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Deed;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Ledger;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Tally;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 事迹的细目和老化以后的计数。细目按记下的先后排；每名玩家有上限，换日以后分批把旧的轻的折成计数。 */
final class Deeds {
    /** 换日以后每次最多看几笔。 */
    private static final int AGED_PER_TICK = 32;

    private record Heap(String actor, String settlement, String kind) { }

    private final TimelineSettings.Keeping keeping;
    private final LinkedHashMap<String, Deed> deeds = new LinkedHashMap<>();
    private final Map<String, LinkedHashSet<String>> byActor = new HashMap<>();
    private final Map<Heap, Integer> tallies = new LinkedHashMap<>();
    private final ArrayDeque<String> aging = new ArrayDeque<>();
    private long agedDay;
    private long order;

    Deeds(TimelineSettings.Keeping keeping, Ledger ledger) {
        this.keeping = keeping;
        this.agedDay = ledger.getAgedDay();
        ledger.getDeedsMap().entrySet().stream()
                .sorted(Comparator.comparingLong(entry -> entry.getValue().getOrder()))
                .forEach(entry -> insert(entry.getKey(), entry.getValue()));
        ledger.getTalliesList().forEach(tally -> tallies.put(
                new Heap(tally.getActor(), tally.getSettlement(), tally.getKind()), tally.getCount()));
    }

    Deed add(String key, Deed.Builder entry, DeedType type, Predicate<String> needed) {
        Deed deed = entry.setOrder(++order).setHeavy(type.heavy())
                .setKind(type.kind().name().toLowerCase(Locale.ROOT)).build();
        insert(key, deed);
        trim(deed, key, needed);
        return deed;
    }

    private void insert(String key, Deed deed) {
        deeds.put(key, deed);
        byActor.computeIfAbsent(deed.getActor(), actor -> new LinkedHashSet<>()).add(key);
        order = Math.max(order, deed.getOrder());
    }

    void replace(String key, Deed deed) {
        // 位置不变。
        deeds.replace(key, deed);
    }

    /** 这名玩家的细目超了：重的超了先折最旧的重的，总数超了先折最旧的轻的。刚记的和日程还用着的不折。 */
    private void trim(Deed added, String key, Predicate<String> needed) {
        LinkedHashSet<String> mine = byActor.get(added.getActor());
        long heavy = mine.stream().filter(one -> deeds.get(one).getHeavy()).count();
        if (heavy > keeping.heavyPerPlayer()) {
            foldOldest(mine, key, needed, Deed::getHeavy);
        }
        if (mine.size() > keeping.detailsPerPlayer()) {
            foldOldest(mine, key, needed, deed -> !deed.getHeavy());
        }
    }

    private void foldOldest(LinkedHashSet<String> mine, String added, Predicate<String> needed,
                            Predicate<Deed> wanted) {
        mine.stream().filter(one -> !one.equals(added) && !needed.test(one) && wanted.test(deeds.get(one)))
                .findFirst().ifPresent(this::fold);
    }

    private void fold(String key) {
        Deed deed = deeds.remove(key);
        byActor.get(deed.getActor()).remove(key);
        tallies.merge(new Heap(deed.getActor(), deed.getPlace().getSettlement(), deed.getKind()), 1, Integer::sum);
    }

    /** 换日以后排队老化，每次看有限的几笔；这一轮刚好看完时返回 true。 */
    boolean age(long world, Predicate<String> needed) {
        long day = Math.floorDiv(world, Clock.DAY);
        if (day > agedDay && aging.isEmpty()) {
            agedDay = day;
            aging.addAll(deeds.keySet());
        }
        if (aging.isEmpty()) {
            return false;
        }
        long oldest = world - keeping.detailDays() * Clock.DAY;
        for (int looked = 0; looked < AGED_PER_TICK && !aging.isEmpty(); looked++) {
            String key = aging.poll();
            Deed deed = deeds.get(key);
            if (deed != null && !deed.getHeavy() && deed.getAt() < oldest && !needed.test(key)) {
                fold(key);
            }
        }
        return aging.isEmpty();
    }

    boolean contains(String key) {
        return deeds.containsKey(key);
    }

    Deed get(String key) {
        return deeds.get(key);
    }

    Stream<Deed> newestFirst() {
        return deeds.sequencedValues().reversed().stream();
    }

    List<Deed> of(String actor) {
        return byActor.getOrDefault(actor, new LinkedHashSet<>()).stream().map(deeds::get).toList();
    }

    /** 细目里提到过的对象。 */
    Set<String> targets() {
        return deeds.values().stream().map(Deed::getTarget).collect(Collectors.toSet());
    }

    int tally(String actor, DeedType.Kind kind) {
        String name = kind.name().toLowerCase(Locale.ROOT);
        return tallies.entrySet().stream()
                .filter(entry -> entry.getKey().actor.equals(actor) && entry.getKey().kind.equals(name))
                .mapToInt(Map.Entry::getValue).sum();
    }

    void write(Ledger.Builder ledger) {
        ledger.setAgedDay(agedDay).putAllDeeds(new TreeMap<>(deeds));
        tallies.forEach((heap, count) -> ledger.addTallies(Tally.newBuilder().setActor(heap.actor)
                .setSettlement(heap.settlement).setKind(heap.kind).setCount(count)));
    }
}
