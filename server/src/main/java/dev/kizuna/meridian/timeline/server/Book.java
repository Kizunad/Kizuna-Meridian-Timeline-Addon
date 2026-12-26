package dev.kizuna.meridian.timeline.server;

import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.InvalidProtocolBufferException;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Condition;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Deed;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Happening;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Ledger;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Person;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Place;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Plan;
import dev.kizuna.meridian.timeline.server.EventType.Act;
import dev.kizuna.meridian.timeline.server.EventType.Cast;
import dev.kizuna.meridian.timeline.server.EventType.Scope;
import dev.kizuna.meridian.timeline.server.EventType.Tone;
import dev.kizuna.meridian.timeline.server.EventType.When;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.SplittableRandom;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * 一个世界的账本：记一笔事迹，当场按登记引出后面的事、改动已经排着的事；到点交给场面。
 * 只算账，不碰世界。同样的账本、种子、登记和输入，得到同样的结果。只在服务端主线程用。
 */
public final class Book {
    public static final int SCHEMA = 1;
    /** 场面说眼下不合适，过这么久再问。 */
    static final long RETRY = 1_200;
    private static final int MAX_HAPPENINGS = 1_024;

    private final TimelineSettings settings;
    private final long seed;
    private Catalog catalog = Catalog.empty();

    private final Deeds deeds;
    private final Agenda agenda = new Agenda();
    private final Map<String, Person> people = new LinkedHashMap<>();
    private final List<Condition> conditions = new ArrayList<>();
    private final List<Happening> happenings = new ArrayList<>();
    private final Map<String, Long> lastHostile = new TreeMap<>();
    private final Map<String, Long> lastOnline = new TreeMap<>();
    private final Set<String> doneOnce = new TreeSet<>();
    private long nextPlan;
    private long debugOffset;
    private boolean dirty;

    public Book(TimelineSettings settings, long seed, Ledger ledger) {
        this.settings = settings;
        this.seed = seed;
        this.deeds = new Deeds(settings.keeping(), ledger);
        this.nextPlan = Math.max(1, ledger.getNextPlan());
        this.debugOffset = ledger.getDebugOffset();
        new TreeMap<>(ledger.getPeopleMap()).forEach(people::put);
        ledger.getPlansMap().forEach(agenda::put);
        conditions.addAll(ledger.getConditionsList());
        happenings.addAll(ledger.getHappeningsList());
        lastHostile.putAll(ledger.getLastHostileMap());
        lastOnline.putAll(ledger.getLastOnlineMap());
        doneOnce.addAll(ledger.getDoneOnceList());
    }

    /** 换一份登记（开服和 /reload）。已经排着的事不动，登记没了的原样留着不执行。 */
    public void use(Catalog next) {
        catalog = next;
    }

    // ── 记事 ──────────────────────────────────────────────

    /** 记一件事；关掉了、或这个编号已经记过，返回 false。 */
    public boolean record(Report report, Clock clock, Stage stage) {
        return record(report, 0, clock, stage);
    }

    private boolean record(Report report, int depth, Clock clock, Stage stage) {
        DeedType type = catalog.deed(report.type())
                .orElseThrow(() -> new IllegalArgumentException("没有登记过的事迹：" + report.type()));
        if (!settings.enabled() || deeds.contains(report.key())) {
            return false;
        }
        boolean known = report.known() || !type.covert();
        Deed.Builder entry = Deed.newBuilder().setType(type.id()).setActor(report.actor())
                .setTarget(report.target()).setPlace(report.place()).setAt(clock.world())
                .addAllWitnesses(report.witnesses()).putAllDetails(report.details()).setDepth(depth).setKnown(known);
        if (known) {
            entry.setKnownAt(clock.world());
        }
        Deed deed = deeds.add(report.key(), entry, type, agenda::causedBy);
        dirty = true;
        turn(type, deed, clock, stage);
        open(report.key(), type, deed, When.DONE, report.companions(), clock);
        if (known) {
            open(report.key(), type, deed, When.KNOWN, report.companions(), clock);
        }
        return true;
    }

    /** 旧档抄来的老账：只记下，算已经传开，不引出也不改动任何事。 */
    public boolean remember(Report report, Clock clock) {
        DeedType type = catalog.deed(report.type())
                .orElseThrow(() -> new IllegalArgumentException("没有登记过的事迹：" + report.type()));
        if (!settings.enabled() || deeds.contains(report.key())) {
            return false;
        }
        // 已经过了人们还会提的日子；说起得晚的那几种要再往前推。
        long stale = clock.world() - (settings.keeping().talkDays() + type.spreads().most()) * Clock.DAY - 1;
        deeds.add(report.key(), Deed.newBuilder().setType(type.id()).setActor(report.actor())
                .setTarget(report.target()).setPlace(report.place()).setAt(clock.world()).setKnown(true)
                .setKnownAt(stale), type, agenda::causedBy);
        dirty = true;
        return true;
    }

    /** 只做一回的事：头一次问返回 true 并记下，以后都是 false。 */
    public boolean once(String key) {
        if (!settings.enabled() || !doneOnce.add(key)) {
            return false;
        }
        dirty = true;
        return true;
    }

    /** 登记过这种事迹没有。 */
    public boolean knows(String type) {
        return catalog.deed(type).isPresent();
    }

    /** 这件事传开了。 */
    public boolean told(String key, Clock clock) {
        Deed deed = deeds.get(key);
        if (!settings.enabled() || deed == null || deed.getKnown()) {
            return false;
        }
        Deed after = deed.toBuilder().setKnown(true).setKnownAt(clock.world()).build();
        deeds.replace(key, after);
        dirty = true;
        catalog.deed(deed.getType()).ifPresent(type -> open(key, type, after, When.KNOWN, List.of(), clock));
        return true;
    }

    /** 这件事赔过、谈妥了。排着的后果由「了结」那笔事迹自己去改。 */
    public boolean settle(String key) {
        Deed deed = deeds.get(key);
        if (deed == null || deed.getSettled()) {
            return false;
        }
        deeds.replace(key, deed.toBuilder().setSettled(true).build());
        dirty = true;
        return true;
    }

    // ── 引出后面的事 ──────────────────────────────────────

    private void open(String key, DeedType type, Deed deed, When when, List<String> companions, Clock clock) {
        for (Catalog.Opening opening : catalog.openings(type)) {
            EventType event = opening.event();
            if (opening.start().when() != when || !allowed(event, deed.getDepth())) {
                continue;
            }
            var random = random(key, event.id());
            if (random.nextInt(100) >= opening.start().chance()) {
                continue;
            }
            Plan plan = plan(key, type, deed, opening);
            if (event.scope() == Scope.PLACE) {
                schedule(plan, opening.start().after(), clock.world(), event, random);
                continue;
            }
            for (String actor : sharers(event, deed.getActor(), companions)) {
                online(actor, clock).ifPresent(now -> schedule(plan.toBuilder().setActor(actor).build(),
                        opening.start().after(), now, event, random));
            }
        }
    }

    private boolean allowed(EventType event, int depth) {
        if (event.deaths() && !settings.choices().worldDeaths()) {
            return false;
        }
        // 到了最后一层只许收场。
        return depth < settings.gates().layers() || event.tone() != Tone.HOSTILE;
    }

    private List<String> sharers(EventType event, String actor, List<String> companions) {
        var sharers = new ArrayList<>(List.of(actor));
        if (settings.choices().companionsShare() && event.tone() == Tone.HOSTILE) {
            companions.stream().filter(one -> !sharers.contains(one)).forEach(sharers::add);
        }
        return sharers;
    }

    private static Plan plan(String key, DeedType type, Deed deed, Catalog.Opening opening) {
        Cast cast = opening.start().cast();
        return Plan.newBuilder().setEvent(opening.event().id()).setPlace(deed.getPlace()).setCause(key)
                .setPerson(cast == Cast.ANYONE ? "" : deed.getTarget()).setKin(cast == Cast.KIN)
                .setDepth(deed.getDepth()).setWeight(type.weight()).build();
    }

    private void schedule(Plan plan, Fields.Days after, long now, EventType event, SplittableRandom random) {
        if (alreadyComing(plan) || diedMeanwhile(plan)) {
            return;
        }
        long due = now + random.nextLong(after.least() * Clock.DAY, after.most() * Clock.DAY + 1);
        long id = nextPlan++;
        agenda.put(id, plan.toBuilder().setDue(due).setExpires(due + event.lasts() * Clock.DAY).build());
        dirty = true;
        if (event.scope() == Scope.PERSON) {
            trim(plan.getActor());
        }
    }

    /** 同一个人为同一种事已经在来的路上；不指名的事按引出它的那笔认。 */
    private boolean alreadyComing(Plan plan) {
        return agenda.ofEvent(plan.getEvent()).stream().map(agenda::get)
                .filter(other -> other.getActor().equals(plan.getActor()))
                .anyMatch(other -> plan.getPerson().isEmpty() ? other.getCause().equals(plan.getCause())
                        : other.getPerson().equals(plan.getPerson()));
    }

    private boolean diedMeanwhile(Plan plan) {
        return !plan.getKin() && dead(plan.getPerson());
    }

    private boolean dead(String person) {
        Person known = people.get(person);
        return known != null && known.getState() == Person.State.DEAD;
    }

    /** 冲着他来的太多了：丢最轻的坏事，一样轻的丢最晚的。已经交给场面的不丢。 */
    private void trim(String actor) {
        List<Long> coming = agenda.ofActor(actor);
        if (coming.size() <= settings.gates().plansPerPlayer()) {
            return;
        }
        long lightest = 0;
        for (long id : coming) {
            Plan plan = agenda.get(id);
            boolean hostile = catalog.event(plan.getEvent()).filter(event -> event.tone() == Tone.HOSTILE).isPresent();
            if (hostile && !plan.getStaged()
                    && (lightest == 0 || plan.getWeight() <= agenda.get(lightest).getWeight())) {
                lightest = id;
            }
        }
        if (lightest != 0) {
            agenda.remove(lightest);
        }
    }

    // ── 改动排着的事 ──────────────────────────────────────

    private void turn(DeedType type, Deed deed, Clock clock, Stage stage) {
        for (Catalog.Turn turn : catalog.turns(type)) {
            for (long id : agenda.ofEvent(turn.event().id())) {
                // 前一条改法可能已经把它拿掉或换掉了。
                Plan plan = agenda.get(id);
                if (plan != null && plan.getEvent().equals(turn.event().id())
                        && matches(turn.change().same(), plan, deed)) {
                    apply(turn.change(), turn.event(), id, plan, clock, stage);
                }
            }
        }
    }

    private static boolean matches(EventType.Same same, Plan plan, Deed deed) {
        return switch (same) {
            case TARGET -> !plan.getPerson().isEmpty() && plan.getPerson().equals(deed.getTarget());
            case PLACE -> Places.same(plan.getPlace(), deed.getPlace());
            case ACTOR -> !plan.getActor().isEmpty() && plan.getActor().equals(deed.getActor());
        };
    }

    private void apply(EventType.Change change, EventType event, long id, Plan plan, Clock clock, Stage stage) {
        dirty = true;
        if (plan.getStaged()) {
            stage.withdraw(event, id, plan);
        }
        Plan.Builder next = plan.toBuilder().setStaged(false);
        long days = change.days() * Clock.DAY;
        switch (change.act()) {
            case CANCEL -> agenda.remove(id);
            case DELAY -> agenda.put(id, next.setDue(plan.getDue() + days).setExpires(plan.getExpires() + days)
                    .build());
            case HASTEN -> {
                // 挪过头的下一次看队头就到点。
                long due = Math.max(plan.getDue() - days, now(plan, clock).orElse(0));
                long earlier = Math.max(0, plan.getDue() - due);
                agenda.put(id, next.setDue(due).setExpires(plan.getExpires() - earlier).build());
            }
            case RECAST -> agenda.put(id, next.setKin(true).build());
            case SWAP -> agenda.put(id, next.setEvent(change.swapTo()).build());
        }
    }

    private OptionalLong now(Plan plan, Clock clock) {
        return plan.getActor().isEmpty() ? OptionalLong.of(clock.world()) : online(plan.getActor(), clock);
    }

    /** 他的在线刻；已经下线的取最后见到他的那一刻，从没见过为空。 */
    private OptionalLong online(String player, Clock clock) {
        OptionalLong now = clock.online(player);
        Long last = lastOnline.get(player);
        return now.isPresent() || last == null ? now : OptionalLong.of(last);
    }

    /** 他下线了，记下这一刻。 */
    public void left(String player, long online) {
        lastOnline.put(player, online);
        dirty = true;
    }

    // ── 人 ────────────────────────────────────────────────

    /** 建一份小传，或改他的名字、长相、本事；活没活着不由这里改。 */
    public void meet(String id, Person person) {
        Person before = people.get(id);
        Person after = before == null ? person : person.toBuilder().setState(before.getState()).build();
        if (!after.equals(before)) {
            people.put(id, after);
            dirty = true;
        }
    }

    public Person person(String id) {
        return people.get(id);
    }

    /** 他死了：归他本人来的事都取消，亲友来的照旧。 */
    public void died(String id, Stage stage) {
        Person before = people.get(id);
        if (before != null && before.getState() != Person.State.DEAD) {
            people.put(id, before.toBuilder().setState(Person.State.DEAD).build());
            dirty = true;
        }
        if (!agenda.involves(id)) {
            return;
        }
        for (var entry : List.copyOf(agenda.all().entrySet())) {
            Plan plan = entry.getValue();
            if (plan.getPerson().equals(id) && !plan.getKin()) {
                drop(entry.getKey(), plan, stage);
            }
        }
    }

    private void drop(long id, Plan plan, Stage stage) {
        agenda.remove(id);
        dirty = true;
        if (plan.getStaged()) {
            catalog.event(plan.getEvent()).ifPresent(event -> stage.withdraw(event, id, plan));
        }
    }

    // ── 到点 ──────────────────────────────────────────────

    /** 看一眼地方和在线玩家的队头，到点的交给场面。 */
    public void tick(Clock clock, Collection<String> online, Stage stage) {
        if (!settings.enabled()) {
            return;
        }
        long world = clock.world();
        if (conditions.removeIf(condition -> condition.getUntil() <= world)) {
            dirty = true;
        }
        bringDue(Agenda.PLACES, world, clock, stage);
        for (String player : online) {
            clock.online(player).ifPresent(now -> {
                lastOnline.put(player, now);
                bringDue(player, now, clock, stage);
            });
        }
        if (deeds.age(world, agenda::causedBy)) {
            forgetStrangers();
            dirty = true;
        }
    }

    private void bringDue(String actor, long now, Clock clock, Stage stage) {
        for (long id : agenda.due(actor, now, plan -> catalog.event(plan.getEvent()).isPresent())) {
            // 前一件演的时候可能把这一件改掉了。
            Plan plan = agenda.get(id);
            if (plan != null) {
                bring(id, plan, catalog.event(plan.getEvent()).orElseThrow(), now, clock, stage);
            }
        }
    }

    private void bring(long id, Plan plan, EventType event, long now, Clock clock, Stage stage) {
        if (now >= plan.getExpires()) {
            expire(id, plan, event, clock, stage);
            return;
        }
        if (plan.getStaged() || plan.getDue() > now) {
            return;
        }
        long held = event.tone() == Tone.HOSTILE && event.scope() == Scope.PERSON
                ? heldUntil(plan.getActor(), now) : now;
        if (held > now) {
            // 不是他的错来晚了：能来的日子跟着往后挪。
            agenda.put(id, plan.toBuilder().setDue(held).setExpires(plan.getExpires() + held - now).build());
            dirty = true;
            return;
        }
        if (event.scene().isEmpty()) {
            complete(id, plan, event, clock);
            return;
        }
        Stage.Answer answer = stage.play(event, id, plan);
        if (agenda.get(id) != plan) {
            // 场面当场报了收场，或演的时候别的事把它改了。
            return;
        }
        dirty = true;
        switch (answer) {
            case DONE -> complete(id, plan, event, clock);
            case TAKEN -> {
                agenda.put(id, plan.toBuilder().setStaged(true).build());
                if (event.tone() == Tone.HOSTILE && event.scope() == Scope.PERSON) {
                    lastHostile.put(plan.getActor(), now);
                }
            }
            case LATER -> agenda.put(id, plan.toBuilder().setDue(now + RETRY).build());
        }
    }

    /** 这名玩家最早到哪一刻才许来带敌意的。 */
    private long heldUntil(String actor, long now) {
        long earliest = settings.gates().newcomerDays() * Clock.DAY;
        Long last = lastHostile.get(actor);
        if (last != null) {
            earliest = Math.max(earliest, last + settings.gates().hostileGapDays() * Clock.DAY);
        }
        return Math.max(now, earliest);
    }

    private void complete(long id, Plan plan, EventType event, Clock clock) {
        agenda.remove(id);
        if (event.tone() == Tone.HOSTILE && event.scope() == Scope.PERSON) {
            online(plan.getActor(), clock).ifPresent(now -> lastHostile.put(plan.getActor(), now));
        }
        change(event, plan, clock.world());
        happened(plan, clock.world(), false);
        dirty = true;
    }

    private void expire(long id, Plan plan, EventType event, Clock clock, Stage stage) {
        drop(id, plan, stage);
        switch (event.missed()) {
            case DROP -> { }
            case HAPPEN -> {
                change(event, plan, clock.world());
                happened(plan, clock.world(), true);
            }
            case SWAP -> {
                EventType other = catalog.event(event.swapTo()).orElseThrow();
                now(plan, clock).ifPresent(now -> agenda.put(nextPlan++, plan.toBuilder().setEvent(other.id())
                        .setStaged(false).setDue(now).setExpires(now + other.lasts() * Clock.DAY).build()));
            }
        }
    }

    private void change(EventType event, Plan plan, long world) {
        if (event.sets().isEmpty()) {
            return;
        }
        // 同一处同一种样子只留一份，时候往后续。
        conditions.removeIf(old -> old.getKey().equals(event.sets()) && Places.same(old.getPlace(), plan.getPlace()));
        conditions.add(Condition.newBuilder().setKey(event.sets()).setPlace(plan.getPlace()).setRadius(event.radius())
                .setFrom(world).setUntil(world + event.lasts() * Clock.DAY).build());
    }

    private void happened(Plan plan, long world, boolean missed) {
        happenings.add(Happening.newBuilder().setEvent(plan.getEvent()).setActor(plan.getActor())
                .setPerson(plan.getPerson()).setPlace(plan.getPlace()).setAt(world).setMissed(missed).build());
        if (happenings.size() > MAX_HAPPENINGS) {
            happenings.removeFirst();
        }
    }

    /** 接下的那件事演完了。收场本身有后果时一并报来，算比原来那件多一层。编号对不上返回 false。 */
    public boolean finish(long id, Report outcome, Clock clock, Stage stage) {
        Plan plan = agenda.get(id);
        if (plan == null) {
            return false;
        }
        agenda.remove(id);
        happened(plan, clock.world(), false);
        dirty = true;
        if (outcome != null) {
            record(outcome, plan.getDepth() + 1, clock, stage);
        }
        return true;
    }

    /** 没演成（没照上面、人散了）：过一会儿再来。 */
    public boolean handBack(long id, Clock clock) {
        Plan plan = agenda.get(id);
        if (plan == null || !plan.getStaged()) {
            return false;
        }
        long due = now(plan, clock).orElse(plan.getDue()) + RETRY;
        agenda.put(id, plan.toBuilder().setStaged(false).setDue(due).build());
        dirty = true;
        return true;
    }

    // ── 查 ────────────────────────────────────────────────

    public Deed deed(String key) {
        return deeds.get(key);
    }

    public Map<Long, Plan> plans() {
        return Map.copyOf(agenda.all());
    }

    /** 某种事里由这笔事迹引出的那一件的编号；没有为 0。 */
    public long planOf(String event, String cause) {
        return agenda.ofEvent(event).stream().filter(id -> agenda.get(id).getCause().equals(cause)).findFirst()
                .orElse(0L);
    }

    /** 这处地方眼下是不是这个样子。 */
    public boolean is(String condition, Place place, long world) {
        return settings.enabled() && conditions.stream().anyMatch(one -> one.getKey().equals(condition)
                && one.getUntil() > world && (Places.within(one.getPlace(), place, one.getRadius())
                || !place.getSettlement().isEmpty() && Places.same(one.getPlace(), place)));
    }

    /** 人们眼下还在说的事，不论在哪儿，新的在前。 */
    public List<Deed> talk(long world, int limit) {
        return told(world).limit(limit).toList();
    }

    /** 这一处的人眼下还在说的事，新的在前；登记里写了 within 的只在出事的地方附近说。 */
    public List<Deed> talkAt(Place here, long world, int limit) {
        return told(world).filter(deed -> {
            int within = catalog.deed(deed.getType()).orElseThrow().within();
            return within == 0 || Places.within(deed.getPlace(), here, within);
        }).limit(limit).toList();
    }

    private Stream<Deed> told(long world) {
        return deeds.newestFirst().filter(deed -> deed.getKnown() && stillTold(deed, world));
    }

    private boolean stillTold(Deed deed, long world) {
        DeedType type = catalog.deed(deed.getType()).orElse(null);
        if (type == null || type.tell().isEmpty()) {
            return false;
        }
        long from = deed.getKnownAt() + spread(deed, type.spreads());
        if (world < from || world > from + settings.keeping().talkDays() * Clock.DAY) {
            return false;
        }
        boolean forgiven = type.kind() != DeedType.Kind.KILL || settings.choices().amendsEraseKills();
        return !deed.getSettled() || !forgiven;
    }

    /** 传到人嘴里要多久：只看种子和这一笔的次序，每次问都一样。 */
    private long spread(Deed deed, Fields.Days days) {
        return new SplittableRandom(seed ^ deed.getOrder())
                .nextLong(days.least() * Clock.DAY, days.most() * Clock.DAY + 1);
    }

    /** 这件事别人说起时用的语言键；没人说起为空。 */
    public String tell(Deed deed) {
        return catalog.deed(deed.getType()).map(DeedType::tell).orElse("");
    }

    /** 快要冲着他来的事，早的在前；只列登记了「旁人怎么提起」的。 */
    public List<Plan> coming(String player, long within, Clock clock) {
        OptionalLong now = clock.online(player);
        if (now.isEmpty()) {
            return List.of();
        }
        return agenda.ofActor(player).stream().map(agenda::get)
                .filter(plan -> plan.getStaged() || plan.getDue() <= now.getAsLong() + within)
                .filter(plan -> catalog.event(plan.getEvent()).filter(event -> !event.hint().isEmpty()).isPresent())
                .sorted((one, other) -> Long.compare(one.getDue(), other.getDue())).toList();
    }

    /** 他做过的事，旧的在前；江湖纪事用。 */
    public List<Deed> deedsOf(String actor) {
        return deeds.of(actor);
    }

    /** 冲着他来过的事，旧的在前；江湖纪事用。 */
    public List<Happening> happenedTo(String player) {
        return happenings.stream().filter(one -> one.getActor().equals(player)).toList();
    }

    public int tally(String actor, DeedType.Kind kind) {
        return deeds.tally(actor, kind);
    }

    // ── 存档 ──────────────────────────────────────────────

    public long debugOffset() {
        return debugOffset;
    }

    /** 调试：世界刻往后拨。 */
    public void advance(long ticks) {
        debugOffset += ticks;
        dirty = true;
    }

    /** 上次问过以后有没有改动。 */
    public boolean takeDirty() {
        boolean changed = dirty;
        dirty = false;
        return changed;
    }

    public Ledger ledger() {
        Ledger.Builder ledger = Ledger.newBuilder().setSchema(SCHEMA).setNextPlan(nextPlan)
                .putAllPeople(people).putAllPlans(agenda.all()).addAllConditions(conditions)
                .addAllHappenings(happenings).putAllLastHostile(lastHostile).putAllLastOnline(lastOnline)
                .addAllDoneOnce(doneOnce).setDebugOffset(debugOffset);
        deeds.write(ledger);
        return ledger.build();
    }

    /** 按键排序写出：同一份账本每次写出的字节都相同。 */
    public static byte[] encode(Ledger ledger) {
        byte[] bytes = new byte[ledger.getSerializedSize()];
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        output.useDeterministicSerialization();
        try {
            ledger.writeTo(output);
        } catch (IOException failure) {
            throw new IllegalStateException("账本写不进内存缓冲", failure);
        }
        output.checkNoSpaceLeft();
        return bytes;
    }

    /** 字节坏了或版本比本模组新都拒绝，不拿一份读不全的账本往下算。 */
    public static Ledger decode(byte[] bytes) {
        Ledger ledger;
        try {
            ledger = Ledger.parseFrom(bytes);
        } catch (InvalidProtocolBufferException failure) {
            throw new IllegalStateException("时间线账本读不出来", failure);
        }
        if (ledger.getSchema() > SCHEMA) {
            throw new IllegalStateException("时间线账本的版本比本模组新：" + ledger.getSchema());
        }
        return ledger;
    }

    private void forgetStrangers() {
        // 日程里没有他的事、细目里也没人提到他了，小传就不留。
        var mentioned = deeds.targets();
        people.keySet().removeIf(id -> !agenda.involves(id) && !mentioned.contains(id));
    }

    private SplittableRandom random(String deed, String event) {
        // 只看种子和两个编号：同一件事不管哪一刻重算，日子都一样。
        return new SplittableRandom(seed ^ ((long) deed.hashCode() << 32) ^ event.hashCode());
    }
}
