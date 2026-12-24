package dev.kizuna.meridian.timeline.server;

import dev.kizuna.meridian.config.TomlFile;
import java.nio.file.Path;
import java.util.Set;
import org.tomlj.TomlTable;

/**
 * config/meridian-timeline.toml：总开关、三件大方向的选择、几道闸和老化的数。
 * 旧文件缺的键按默认补上写回；不认识的键和越界的值拒绝启动，免得写错了还以为生效。
 */
public record TimelineSettings(boolean enabled, Choices choices, Gates gates, Keeping keeping) {
    public static final String FILE = "meridian-timeline.toml";
    private static final String DEFAULT_RESOURCE = "/" + FILE;
    private static final TomlFile TOML = new TomlFile(FILE);
    private static final Set<String> KEYS = Set.of("enabled", "world_deaths", "amends_erase_kills",
            "companions_share", "hostile_gap_days", "newcomer_days", "plans_per_player", "layers", "detail_days",
            "details_per_player", "heavy_per_player", "talk_days");
    private static final int MAX_DAYS = 10_000;
    private static final int MAX_PLANS = 256;
    private static final int MAX_LAYERS = 16;
    private static final int MAX_DETAILS = 4_096;

    /** 世界自己会不会死人；杀人了结以后还提不提；同伴跟不跟着被找上。 */
    public record Choices(boolean worldDeaths, boolean amendsEraseKills, boolean companionsShare) { }

    /** 坏事不扎堆、新人护着、同时排几件、一件事最多往下几层。 */
    public record Gates(int hostileGapDays, int newcomerDays, int plansPerPlayer, int layers) { }

    /** 细目留几日、每人留几笔、重的留几笔、传开以后提几日。 */
    public record Keeping(int detailDays, int detailsPerPlayer, int heavyPerPlayer, int talkDays) { }

    public static TimelineSettings load(Path path) {
        return TomlFile.load(path, TimelineSettings.class, DEFAULT_RESOURCE, TimelineSettings::parse);
    }

    /** 随包默认值，单测用。 */
    public static TimelineSettings defaults() {
        return parse(TomlFile.resource(TimelineSettings.class, DEFAULT_RESOURCE));
    }

    public static TimelineSettings parse(String text) {
        TomlTable root = TOML.parse(text);
        TOML.checkKeys(root, KEYS, "");
        var choices = new Choices(flag(root, "world_deaths"), flag(root, "amends_erase_kills"),
                flag(root, "companions_share"));
        var gates = new Gates(whole(root, "hostile_gap_days", 0, MAX_DAYS), whole(root, "newcomer_days", 0, MAX_DAYS),
                whole(root, "plans_per_player", 1, MAX_PLANS), whole(root, "layers", 1, MAX_LAYERS));
        var keeping = new Keeping(whole(root, "detail_days", 1, MAX_DAYS),
                whole(root, "details_per_player", 1, MAX_DETAILS), whole(root, "heavy_per_player", 0, MAX_DETAILS),
                whole(root, "talk_days", 1, MAX_DAYS));
        if (keeping.heavyPerPlayer > keeping.detailsPerPlayer) {
            throw TOML.invalid("heavy_per_player 不能大于 details_per_player");
        }
        return new TimelineSettings(flag(root, "enabled"), choices, gates, keeping);
    }

    private static boolean flag(TomlTable table, String key) {
        if (!table.isBoolean(key)) {
            throw TOML.invalid(key + " 要写 true 或 false：" + table.get(key));
        }
        return table.getBoolean(key);
    }

    private static int whole(TomlTable table, String key, int minimum, int maximum) {
        if (!table.isLong(key)) {
            throw TOML.invalid(key + " 要写整数：" + table.get(key));
        }
        long value = table.getLong(key);
        if (value < minimum || value > maximum) {
            throw TOML.invalid(key + " 要在 " + minimum + " 到 " + maximum + " 之间：" + value);
        }
        return (int) value;
    }
}
