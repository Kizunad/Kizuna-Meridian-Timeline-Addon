package dev.kizuna.meridian.timeline.server;

import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Plan;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * 排着的事，按日子排队。冲地方的一条队，每名玩家各一条队，每次只看队头；
 * 另按事的种类和冲着的玩家各记一份编号，改动和数件数时不扫全表。
 */
final class Agenda {
    /** 冲地方的那条队。 */
    static final String PLACES = "";

    private record Turn(long at, long id) { }

    private final TreeMap<Long, Plan> plans = new TreeMap<>();
    private final Map<String, TreeSet<Turn>> queues = new HashMap<>();
    private final Map<String, TreeSet<Long>> byEvent = new HashMap<>();
    private final Map<String, TreeSet<Long>> byActor = new HashMap<>();
    private final Map<String, Integer> causes = new HashMap<>();
    private final Map<String, Integer> people = new HashMap<>();

    void put(long id, Plan plan) {
        remove(id);
        plans.put(id, plan);
        queues.computeIfAbsent(plan.getActor(), key -> queue()).add(turn(id, plan));
        byEvent.computeIfAbsent(plan.getEvent(), key -> new TreeSet<>()).add(id);
        byActor.computeIfAbsent(plan.getActor(), key -> new TreeSet<>()).add(id);
        causes.merge(plan.getCause(), 1, Integer::sum);
        people.merge(plan.getPerson(), 1, Integer::sum);
    }

    void remove(long id) {
        Plan plan = plans.remove(id);
        if (plan == null) {
            return;
        }
        queues.get(plan.getActor()).remove(turn(id, plan));
        byEvent.get(plan.getEvent()).remove(id);
        byActor.get(plan.getActor()).remove(id);
        causes.computeIfPresent(plan.getCause(), (key, count) -> count == 1 ? null : count - 1);
        people.computeIfPresent(plan.getPerson(), (key, count) -> count == 1 ? null : count - 1);
    }

    Plan get(long id) {
        return plans.get(id);
    }

    Map<Long, Plan> all() {
        return plans;
    }

    List<Long> ofEvent(String event) {
        return List.copyOf(byEvent.getOrDefault(event, new TreeSet<>()));
    }

    List<Long> ofActor(String actor) {
        return List.copyOf(byActor.getOrDefault(actor, new TreeSet<>()));
    }

    /** 这条队里到了点的，早的在前；live 说这一件眼下认不认识，不认识的原样留着。 */
    List<Long> due(String actor, long now, Predicate<Plan> live) {
        var due = new ArrayList<Long>();
        for (Turn turn : queues.getOrDefault(actor, queue())) {
            if (turn.at > now) {
                break;
            }
            if (live.test(plans.get(turn.id))) {
                due.add(turn.id);
            }
        }
        return due;
    }

    /** 还有日程由这笔事迹引出。 */
    boolean causedBy(String deed) {
        return causes.containsKey(deed);
    }

    boolean involves(String person) {
        return people.containsKey(person);
    }

    private static Turn turn(long id, Plan plan) {
        // 已经交给场面的不再叫，只等它过期。
        return new Turn(plan.getStaged() ? plan.getExpires() : plan.getDue(), id);
    }

    private static TreeSet<Turn> queue() {
        return new TreeSet<>(Comparator.comparingLong(Turn::at).thenComparingLong(Turn::id));
    }
}
