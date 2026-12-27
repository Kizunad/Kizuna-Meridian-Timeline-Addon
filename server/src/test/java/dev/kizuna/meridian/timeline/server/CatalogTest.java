package dev.kizuna.meridian.timeline.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

/** 登记写错时当场失败，报错里点得出是哪一份、哪一栏。 */
public class CatalogTest {
    private static final String DEED = "{'kind':'spare','weight':2}";
    private static final String TAIL = "'tone':'plain','lasts':3,'starts':[{'deed':'d','after':[1,2]}]}";

    private static Catalog read(String deed, String event) {
        return read(deed, Map.of("e", event));
    }

    private static Catalog read(String deed, Map<String, String> events) {
        var parsed = new HashMap<String, JsonElement>();
        events.forEach((id, text) -> parsed.put(id, json(text)));
        return Catalog.of(Map.of("d", json(deed)), parsed, Set.of("scene"));
    }

    private static JsonElement json(String text) {
        return JsonParser.parseString(text.replace('\'', '"'));
    }

    private static void refused(String part, String deed, String event) {
        var failure = assertThrows(IllegalArgumentException.class, () -> read(deed, event));
        assertTrue(failure.getMessage(), failure.getMessage().contains(part));
    }

    @Test
    public void aGoodPairIsRead() {
        Catalog catalog = read(DEED, "{'scope':'person','scene':'scene'," + TAIL);
        assertEquals(1, catalog.openings(catalog.deed("d").orElseThrow()).size());
    }

    @Test
    public void huntingAndMakingAreTheirOwnKinds() {
        String quiet = "{'scope':'person','scene':'scene'," + TAIL;
        assertEquals(DeedType.Kind.HUNT, read("{'kind':'hunt','weight':2}", quiet).deed("d").orElseThrow().kind());
        assertEquals(DeedType.Kind.CRAFT, read("{'kind':'craft','weight':1}", quiet).deed("d").orElseThrow().kind());
    }

    @Test
    public void mistakesNameTheField() {
        String good = "{'scope':'person','scene':'scene'," + TAIL;
        refused("weight", "{'kind':'spare'}", good);
        refused("wieght", "{'kind':'spare','weight':1,'wieght':1}", good);
        refused("kind", "{'kind':'sparing','weight':1}", good);
        refused("weight", "{'kind':'spare','weight':4}", good);
        refused("spreads", "{'kind':'find','weight':1,'spreads':[1,2]}", good);
        refused("within", "{'kind':'find','weight':1,'tell':'t','within':0}", good);
        refused("场面", DEED, "{'scope':'person','scene':'other'," + TAIL);
        refused("scene", DEED, "{'scope':'person'," + TAIL);
        refused("sets", DEED, "{'scope':'person','scene':'scene','sets':'x'," + TAIL);
        refused("swap_to", DEED, "{'scope':'person','scene':'scene','missed':'swap'," + TAIL);
        refused("事迹 x", DEED, good.replace("'deed':'d'", "'deed':'x'"));
        refused("after", DEED, good.replace("[1,2]", "[2,1]"));
        refused("days", DEED, good.replace("'lasts'", "'changed_by':[{'deed':'d','same':'actor','do':'delay'}],'lasts'"));
    }

    @Test
    public void swappingInACircleIsRefused() {
        String one = "{'scope':'person','scene':'scene','missed':'swap','swap_to':'f'," + TAIL;
        String other = one.replace("'swap_to':'f'", "'swap_to':'e'");
        assertThrows(IllegalArgumentException.class, () -> read(DEED, Map.of("e", one, "f", other)));
    }

    @Test
    public void theShippedConfigIsValid() {
        assertTrue(TimelineSettings.defaults().enabled());
        assertThrows(IllegalArgumentException.class, () -> TimelineSettings.parse("enabled = true"));
    }
}
