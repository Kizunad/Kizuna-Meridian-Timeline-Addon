package dev.kizuna.meridian.timeline.server;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Ledger;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Person;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Place;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Plan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;

/** 账本整条链：记事引出后面的事、改动排着的事、到点、几道闸、传开与了结、老化和存档。 */
public class BookTest {
    private static final String JIA = "player-jia";
    private static final String YI = "player-yi";
    private static final String BOSS = "robber-1";
    private static final long SEED = 42;
    private static final Place PASS = Place.newBuilder().setDimension("minecraft:overworld").setX(100).setZ(100)
            .build();
    private static final Place FAR = Place.newBuilder().setDimension("minecraft:overworld").setX(9_000).build();
    private static final Place TOWN = Place.newBuilder().setDimension("minecraft:overworld").setX(2_000)
            .setSettlement("town/1").build();

    private final FakeClock clock = new FakeClock();
    private final FakeStage stage = new FakeStage();
    private Book book;

    private static final class FakeClock implements Clock {
        long world = 100 * DAY;
        final Map<String, Long> online = new HashMap<>(Map.of(JIA, 50 * DAY, YI, 50 * DAY));

        @Override
        public long world() {
            return world;
        }

        @Override
        public OptionalLong online(String player) {
            Long now = online.get(player);
            return now == null ? OptionalLong.empty() : OptionalLong.of(now);
        }

        void pass(long ticks) {
            world += ticks;
            online.replaceAll((player, now) -> now + ticks);
        }
    }

    private static final class FakeStage implements Stage {
        final List<String> played = new ArrayList<>();
        final List<Long> ids = new ArrayList<>();
        final List<Long> withdrawn = new ArrayList<>();
        Answer answer = Answer.TAKEN;

        @Override
        public Answer play(EventType event, long id, Plan plan) {
            played.add(event.id() + ">" + plan.getActor());
            ids.add(id);
            return answer;
        }

        @Override
        public void withdraw(EventType event, long id, Plan plan) {
            withdrawn.add(id);
        }
    }

    @Before
    public void open() {
        book = book(TimelineSettings.defaults());
    }

    private static Book book(TimelineSettings settings) {
        var book = new Book(settings, SEED, Ledger.getDefaultInstance());
        book.use(catalog());
        return book;
    }

    private static TimelineSettings settings(String key, String value) {
        String text = dev.kizuna.meridian.config.TomlFile.resource(TimelineSettings.class,
                "/" + TimelineSettings.FILE);
        String changed = text.replaceAll("(?m)^" + key + " = .*$", key + " = " + value);
        assertFalse("默认配置里没有 " + key, changed.equals(text));
        return TimelineSettings.parse(changed);
    }

    private static Catalog catalog() {
        var deeds = new HashMap<String, JsonElement>();
        deeds.put("spared", json("{'kind':'spare','weight':2,'tell':'t'}"));
        deeds.put("slain", json("{'kind':'kill','weight':3,'covert':true,'tell':'t'}"));
        deeds.put("robbed", json("{'kind':'steal','weight':1,'covert':true,'tell':'t'}"));
        deeds.put("rumble", json("{'kind':'hurt','weight':1}"));
        deeds.put("found", json("{'kind':'find','weight':3,'tell':'t','spreads':[2,4],'within':500}"));
        deeds.put("paid", json("{'kind':'amends','weight':1}"));
        var events = new HashMap<String, JsonElement>();
        events.put("return", json("{'scope':'person','scene':'road','tone':'hostile','lasts':10,'hint':'h',"
                + "'starts':[{'deed':'spared','after':[3,5],'cast':'target'}],"
                + "'changed_by':[{'deed':'slain','same':'target','do':'cancel'},"
                + "{'deed':'rumble','same':'actor','do':'delay','days':2},"
                + "{'kind':'amends','same':'actor','do':'swap','swap_to':'thanks'}]}"));
        events.put("thanks", json("{'scope':'person','scene':'visit','tone':'kind','lasts':5}"));
        events.put("quiet", json("{'scope':'place','sets':'road_quiet','radius':300,'tone':'plain','lasts':10,"
                + "'starts':[{'deed':'slain','after':[0,0]}]}"));
        events.put("brother", json("{'scope':'person','scene':'visit','tone':'hostile','lasts':3,"
                + "'starts':[{'deed':'robbed','after':[1,1],'cast':'kin','when':'known'}]}"));
        events.put("raid", json("{'scope':'place','sets':'shop_empty','tone':'plain','lasts':2,'deaths':true,"
                + "'starts':[{'deed':'rumble','after':[1,1]}]}"));
        return Catalog.of(deeds, events, Set.of("road", "visit"));
    }

    private static JsonElement json(String text) {
        return JsonParser.parseString(text.replace('\'', '"'));
    }

    private boolean did(String key, String type, String target) {
        return book.record(Report.of(key, type, JIA, target, PASS), clock, stage);
    }

    private void tick() {
        book.tick(clock, clock.online.keySet(), stage);
    }

    private Plan only(String event) {
        List<Plan> plans = book.plans().values().stream().filter(plan -> plan.getEvent().equals(event)).toList();
        assertEquals(event, 1, plans.size());
        return plans.getFirst();
    }

    private boolean pending(String event) {
        return book.plans().values().stream().anyMatch(plan -> plan.getEvent().equals(event));
    }

    // ── 引出 ──

    @Test
    public void aDeedOpensItsEventWithinTheDays() {
        assertTrue(did("a", "spared", BOSS));
        Plan plan = only("return");
        long days = plan.getDue() - 50 * Clock.DAY;
        assertTrue("日子不在三到五日里：" + days, days >= 3 * Clock.DAY && days <= 5 * Clock.DAY);
        assertEquals(BOSS, plan.getPerson());
        assertEquals("a", plan.getCause());
    }

    @Test
    public void theSameDeedCountsOnce() {
        assertTrue(did("a", "spared", BOSS));
        assertFalse(did("a", "spared", BOSS));
        assertEquals(1, book.plans().size());
    }

    @Test
    public void twoSparedBossesEachComeBack() {
        did("a", "spared", BOSS);
        did("b", "spared", "robber-2");
        assertEquals(2, book.plans().size());
        // 同一个人已经在来的路上，不再添一趟。
        did("c", "spared", BOSS);
        assertEquals(2, book.plans().size());
    }

    @Test
    public void anUnregisteredDeedIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> did("a", "nothing", ""));
    }

    @Test
    public void oldSavesAreRememberedWithoutConsequences() {
        assertTrue(book.remember(Report.of("old", "spared", JIA, BOSS, Place.getDefaultInstance()), clock));
        assertTrue(book.plans().isEmpty());
        assertTrue("老账又被人说起", book.talk(clock.world, 10).isEmpty());
        assertFalse(did("old", "spared", BOSS));
    }

    @Test
    public void onceIsRememberedInTheSave() {
        assertTrue(book.once("story/old"));
        book = new Book(TimelineSettings.defaults(), SEED, book.ledger());
        assertFalse(book.once("story/old"));
    }

    // ── 改动 ──

    @Test
    public void killingHimCancelsHisReturnAndQuietsTheRoad() {
        did("a", "spared", BOSS);
        did("b", "spared", "robber-2");
        did("c", "slain", BOSS);
        assertEquals("robber-2", only("return").getPerson());
        tick();
        assertTrue(book.is("road_quiet", PASS, clock.world));
        assertFalse("远处也清静了", book.is("road_quiet", FAR, clock.world));
        clock.pass(10 * Clock.DAY);
        assertFalse("过了十天还清静", book.is("road_quiet", PASS, clock.world));
    }

    @Test
    public void delayAndSwapKeepThePerson() {
        did("a", "spared", BOSS);
        long due = only("return").getDue();
        did("b", "rumble", "");
        assertEquals(due + 2 * Clock.DAY, only("return").getDue());
        did("c", "paid", "");
        assertFalse(pending("return"));
        assertEquals(BOSS, only("thanks").getPerson());
    }

    @Test
    public void anotherPlayersDeedLeavesMyPlansAlone() {
        did("a", "spared", BOSS);
        long due = only("return").getDue();
        book.record(Report.of("b", "rumble", YI, "", PASS), clock, stage);
        assertEquals(due, only("return").getDue());
    }

    @Test
    public void deathCancelsHisOwnComingButNotHisKins() {
        book.meet(BOSS, Person.newBuilder().setName("甲").build());
        did("a", "spared", BOSS);
        did("b", "robbed", BOSS);
        book.died(BOSS, stage);
        assertFalse(pending("return"));
        assertTrue(only("brother").getKin());
        did("c", "spared", BOSS);
        assertFalse("死人又排上了", pending("return"));
    }

    // ── 传开与了结 ──

    @Test
    public void anUnseenDeedWaitsUntilItIsTold() {
        book.record(Report.of("a", "robbed", JIA, "x", PASS).unseen(), clock, stage);
        assertFalse(pending("brother"));
        assertTrue(book.talk(clock.world, 10).isEmpty());
        assertTrue(book.told("a", clock));
        assertTrue(pending("brother"));
        assertEquals(1, book.talk(clock.world, 10).size());
        assertFalse("传开了两次", book.told("a", clock));
    }

    @Test
    public void amendsHushATheftButNotAKilling() {
        did("theft", "robbed", "x");
        did("death", "slain", "y");
        book.settle("theft");
        book.settle("death");
        assertEquals(List.of("slain"), book.talk(clock.world, 10).stream().map(deed -> deed.getType()).toList());
    }

    @Test
    public void theChoiceCanEraseKillings() {
        book = book(settings("amends_erase_kills", "true"));
        did("death", "slain", "y");
        book.settle("death");
        assertTrue(book.talk(clock.world, 10).isEmpty());
    }

    @Test
    public void aFindIsTalkedAboutNearbySomeDaysLater() {
        did("a", "found", "");
        Place near = PASS.toBuilder().setX(PASS.getX() + 500).build();
        clock.pass(2 * Clock.DAY - 1);
        assertTrue("没到两日就有人说起", book.talkAt(near, clock.world, 10).isEmpty());
        clock.pass(2 * Clock.DAY + 1);
        assertEquals(1, book.talkAt(near, clock.world, 10).size());
        assertTrue("圈外也说起", book.talkAt(near.toBuilder().setX(near.getX() + 1).build(), clock.world, 10)
                .isEmpty());
        assertEquals("不问在哪儿的照样查得到", 1, book.talk(clock.world, 10).size());
        clock.pass(10 * Clock.DAY);
        assertTrue("过了十日还在说", book.talkAt(near, clock.world, 10).isEmpty());
    }

    @Test
    public void anOldFindIsNeverTalkedAbout() {
        book.remember(Report.of("a", "found", JIA, "", PASS), clock);
        for (int day = 0; day <= 5; day++) {
            assertTrue("老账又被人说起", book.talk(clock.world, 10).isEmpty());
            clock.pass(Clock.DAY);
        }
    }

    @Test
    public void talkWithoutACircleIsHeardEverywhere() {
        did("a", "spared", BOSS);
        assertEquals(1, book.talkAt(FAR, clock.world, 10).size());
    }

    @Test
    public void talkFadesAfterTenDays() {
        did("a", "spared", BOSS);
        clock.pass(11 * Clock.DAY);
        assertTrue(book.talk(clock.world, 10).isEmpty());
    }

    // ── 到点和闸 ──

    @Test
    public void aDueEventIsPlayedOnceAndFinished() {
        did("a", "spared", BOSS);
        tick();
        assertTrue("没到日子就来了", stage.played.isEmpty());
        clock.pass(5 * Clock.DAY);
        tick();
        tick();
        assertEquals(List.of("return>" + JIA), stage.played);
        long id = stage.ids.getFirst();
        assertTrue(book.finish(id, Report.of("b", "slain", JIA, BOSS, PASS), clock, stage));
        assertFalse(book.finish(id, null, clock, stage));
        assertEquals("收场该多一层", 1, book.deed("b").getDepth());
        assertEquals(1, book.happenedTo(JIA).size());
    }

    @Test
    public void anOfflinePlayerIsLeftAlone() {
        did("a", "spared", BOSS);
        clock.online.remove(JIA);
        clock.pass(400 * Clock.DAY);
        tick();
        assertTrue(stage.played.isEmpty());
        assertTrue(pending("return"));
    }

    @Test
    public void anOutcomeReportedAfterHeLeftStillCounts() {
        did("a", "spared", BOSS);
        clock.pass(5 * Clock.DAY);
        tick();
        long left = clock.online.remove(JIA);
        book.left(JIA, left);
        clock.world += 7 * Clock.DAY;
        book.finish(stage.ids.getFirst(), Report.of("b", "spared", JIA, BOSS, PASS), clock, stage);
        assertTrue("没照他下线那一刻排", only("return").getDue() <= left + 5 * Clock.DAY);
    }

    @Test
    public void hostileCallersKeepTheirDistance() {
        did("a", "spared", BOSS);
        did("b", "spared", "robber-2");
        clock.pass(5 * Clock.DAY);
        tick();
        assertEquals(1, stage.played.size());
        clock.pass(2 * Clock.DAY - 1);
        tick();
        assertEquals("没隔两日又来一拨", 1, stage.played.size());
        clock.pass(1);
        tick();
        assertEquals(2, stage.played.size());
    }

    @Test
    public void newcomersAreSpared() {
        clock.online.put(JIA, 0L);
        did("a", "robbed", "x");
        clock.pass(Clock.DAY);
        tick();
        assertTrue(stage.played.isEmpty());
        clock.pass(Clock.DAY);
        tick();
        assertEquals(1, stage.played.size());
    }

    @Test
    public void aRefusedSceneIsAskedAgainThenExpires() {
        stage.answer = Stage.Answer.LATER;
        did("a", "robbed", "x");
        clock.pass(Clock.DAY);
        tick();
        tick();
        assertEquals("还没到时候又问了一遍", 1, stage.played.size());
        clock.pass(Book.RETRY);
        tick();
        assertEquals(2, stage.played.size());
        clock.pass(3 * Clock.DAY);
        tick();
        assertFalse(pending("brother"));
    }

    @Test
    public void cancellingATakenSceneWithdrawsIt() {
        did("a", "spared", BOSS);
        clock.pass(5 * Clock.DAY);
        tick();
        did("b", "slain", BOSS);
        assertEquals(stage.ids, stage.withdrawn);
    }

    @Test
    public void handingBackBringsItAgain() {
        did("a", "spared", BOSS);
        clock.pass(5 * Clock.DAY);
        tick();
        assertTrue(book.handBack(stage.ids.getFirst(), clock));
        clock.pass(2 * Clock.DAY);
        tick();
        assertEquals(2, stage.played.size());
    }

    @Test
    public void tooManyGrudgesDropTheLightest() {
        book = book(settings("plans_per_player", "2"));
        did("a", "spared", BOSS);
        did("b", "spared", "robber-2");
        did("c", "robbed", "x");
        assertFalse("该丢最轻的", pending("brother"));
        assertEquals(2, book.plans().size());
    }

    @Test
    public void theLastLayerOpensNoNewGrudge() {
        book = book(settings("layers", "1"));
        did("a", "spared", BOSS);
        clock.pass(5 * Clock.DAY);
        tick();
        book.finish(stage.ids.getFirst(), Report.of("b", "spared", JIA, BOSS, PASS), clock, stage);
        assertNotNull(book.deed("b"));
        assertFalse(pending("return"));
    }

    // ── 三件大方向的选择和总开关 ──

    @Test
    public void worldDeathsCanBeTurnedOff() {
        did("a", "rumble", "");
        assertTrue(pending("raid"));
        book = book(settings("world_deaths", "false"));
        did("a", "rumble", "");
        assertFalse(pending("raid"));
    }

    @Test
    public void companionsAreDraggedInOnlyWhenChosen() {
        Report report = Report.of("a", "spared", JIA, BOSS, PASS).beside(List.of(YI));
        book.record(report, clock, stage);
        assertEquals(1, book.plans().size());
        book = book(settings("companions_share", "true"));
        book.record(report, clock, stage);
        assertEquals(2, book.plans().size());
    }

    @Test
    public void turnedOffItKeepsTheLedgerAndDoesNothing() {
        did("a", "spared", BOSS);
        Ledger saved = book.ledger();
        book = new Book(settings("enabled", "false"), SEED, saved);
        book.use(catalog());
        assertFalse(did("b", "spared", "robber-2"));
        clock.pass(5 * Clock.DAY);
        tick();
        assertTrue(stage.played.isEmpty());
        assertEquals(saved, book.ledger());
    }

    // ── 老化和存档 ──

    @Test
    public void lightDeedsFadeIntoCountsAndHeavyOnesStay() {
        did("theft", "robbed", "x");
        did("death", "slain", "y");
        clock.pass(31 * Clock.DAY);
        // 头一回把过期的日程划掉，第二日再看就没有日程用着它了。
        tick();
        clock.pass(Clock.DAY);
        tick();
        assertNull(book.deed("theft"));
        assertNotNull(book.deed("death"));
        assertEquals(1, book.tally(JIA, DeedType.Kind.STEAL));
    }

    @Test
    public void detailsAreCappedPerPlayer() {
        book = book(settings("details_per_player", "64"));
        for (int index = 0; index < 100; index++) {
            did("fight/" + index, "rumble", "");
        }
        // 日程还用着的不折，所以先让它们过去。
        clock.pass(5 * Clock.DAY);
        tick();
        for (int index = 100; index < 200; index++) {
            did("fight/" + index, "paid", "");
        }
        assertTrue("细目没有封顶：" + book.deedsOf(JIA).size(), book.deedsOf(JIA).size() <= 100);
        assertEquals(200, book.deedsOf(JIA).size() + book.tally(JIA, DeedType.Kind.HURT)
                + book.tally(JIA, DeedType.Kind.AMENDS));
    }

    @Test
    public void theLedgerSurvivesARoundTripAndKeepsGoing() {
        book.meet(BOSS, Person.newBuilder().setName("甲").build());
        did("a", "spared", BOSS);
        did("b", "slain", "y");
        tick();
        byte[] bytes = Book.encode(book.ledger());
        book = new Book(TimelineSettings.defaults(), SEED, Book.decode(bytes));
        book.use(catalog());
        assertArrayEquals(bytes, Book.encode(book.ledger()));
        assertTrue(book.is("road_quiet", PASS, clock.world));
        clock.pass(5 * Clock.DAY);
        tick();
        assertEquals(List.of("return>" + JIA), stage.played);
    }

    @Test
    public void plansWhoseRegistrationIsGoneAreKeptUntouched() {
        did("a", "spared", BOSS);
        book.use(Catalog.empty());
        clock.pass(400 * Clock.DAY);
        tick();
        assertTrue(pending("return"));
        assertTrue(stage.played.isEmpty());
    }

    @Test
    public void aNewerOrBrokenLedgerIsRefused() {
        byte[] newer = Ledger.newBuilder().setSchema(Book.SCHEMA + 1).build().toByteArray();
        assertThrows(IllegalStateException.class, () -> Book.decode(newer));
        assertThrows(IllegalStateException.class, () -> Book.decode(new byte[] {1, 2, 3}));
    }

    @Test
    public void upcomingEventsCanBeHintedAt() {
        did("a", "spared", BOSS);
        assertTrue(book.coming(JIA, Clock.DAY, clock).isEmpty());
        assertEquals(1, book.coming(JIA, 5 * Clock.DAY, clock).size());
        assertTrue(book.coming(YI, 5 * Clock.DAY, clock).isEmpty());
    }

    @Test
    public void townsAreMatchedByNameNotDistance() {
        book.record(Report.of("a", "slain", JIA, "y", TOWN), clock, stage);
        tick();
        assertTrue(book.is("road_quiet", TOWN.toBuilder().setX(2_900).build(), clock.world));
    }
}
