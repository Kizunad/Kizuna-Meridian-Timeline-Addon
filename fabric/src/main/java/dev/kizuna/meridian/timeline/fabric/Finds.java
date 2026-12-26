package dev.kizuna.meridian.timeline.fabric;

import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Deed;
import dev.kizuna.meridian.timeline.server.Report;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 寻得：世上只有一件的东西（神兵）头一回被人拿到，和后来换了主人。谁、哪件、在哪、从谁手里都记下，
 * 过几天附近的人会说起。眼下在谁手里由管那件东西的仓记，这里只记发生过的事。
 */
public final class Finds {
    /** 附带里写物品编号的那一栏。 */
    public static final String ITEM = "item";
    static final String EMERGED = "meridian_timeline:find_emerged";
    static final String PASSED = "meridian_timeline:find_passed";
    /** 通用的两句；有自己那句的在后面接上物品编号。 */
    static final String EMERGED_KEY = "timeline.meridian_timeline.find_emerged";
    static final String PASSED_KEY = "timeline.meridian_timeline.find_passed";
    private static final String CASE = "find/";

    private Finds() { }

    /**
     * 出世：头一回被人拿到。同一件只记一次，再报返回 false。
     *
     * @param item 物品编号
     * @param where 在哪儿拿到的
     * @param from 从谁手里：人物键或玩家 UUID；从遗迹里取的写空串
     */
    public static boolean emerged(ServerPlayer finder, Identifier item, BlockPos where, String from) {
        return record(finder, CASE + item + "/emerged", EMERGED, item, where, from);
    }

    /** 易主：到了另一名玩家手里，买的、捡的、夺的都算。from 是前一位主人。 */
    public static boolean passed(ServerPlayer owner, Identifier item, BlockPos where, String from) {
        String key = CASE + item + "/passed/" + Timeline.now(owner.level().getServer()) + "/" + owner.getStringUUID();
        return record(owner, key, PASSED, item, where, from);
    }

    private static boolean record(ServerPlayer player, String key, String type, Identifier item, BlockPos where,
                                  String from) {
        MinecraftServer server = player.level().getServer();
        return Timeline.record(server, Report.of(key, type, player.getStringUUID(), from,
                Timeline.place(player.level(), where, "")).with(Map.of(ITEM, item.toString())));
    }

    /** 有写给这件东西的一句就用那一句，没有就用通用的那句，填上它的名字。 */
    static Component saying(String tell, Deed deed) {
        Identifier item = Identifier.tryParse(deed.getDetailsOrDefault(ITEM, ""));
        if (item == null || item.getPath().isEmpty()) {
            return Component.translatable(tell);
        }
        String own = tell + "." + item.toLanguageKey();
        return Language.getInstance().has(own) ? Component.translatable(own)
                : Component.translatable(tell, Component.translatable(item.toLanguageKey("item")));
    }
}
