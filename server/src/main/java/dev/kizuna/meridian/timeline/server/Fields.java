package dev.kizuna.meridian.timeline.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 严格地读一份登记：缺键、多键、类型不对都带着文件名报错。 */
record Fields(String source, JsonObject json) {
    /** 几日到几日，含两头。 */
    record Days(int least, int most) { }

    static Fields of(String source, JsonElement element) {
        if (!element.isJsonObject()) {
            throw new IllegalArgumentException(source + "：要写成一个对象");
        }
        return new Fields(source, element.getAsJsonObject());
    }

    Fields allow(Set<String> keys) {
        for (String key : json.keySet()) {
            if (!keys.contains(key)) {
                throw invalid("有不认识的键 " + key);
            }
        }
        return this;
    }

    boolean has(String key) {
        return json.has(key);
    }

    String text(String key) {
        if (!has(key)) {
            throw invalid("缺 " + key);
        }
        String value = primitive(key).getAsString();
        if (value.isBlank()) {
            throw invalid(key + " 不能为空");
        }
        return value;
    }

    String text(String key, String absent) {
        return has(key) ? text(key) : absent;
    }

    boolean flag(String key, boolean absent) {
        if (!has(key)) {
            return absent;
        }
        if (!primitive(key).getAsJsonPrimitive().isBoolean()) {
            throw invalid(key + " 要写 true 或 false");
        }
        return json.get(key).getAsBoolean();
    }

    int whole(String key, int minimum, int maximum) {
        if (!has(key)) {
            throw invalid("缺 " + key);
        }
        return whole(key, primitive(key), minimum, maximum);
    }

    int whole(String key, int minimum, int maximum, int absent) {
        return has(key) ? whole(key, minimum, maximum) : absent;
    }

    Days days(String key, int maximum) {
        JsonArray pair = array(key);
        if (pair.size() != 2) {
            throw invalid(key + " 要写成 [最少, 最多]");
        }
        var days = new Days(whole(key, pair.get(0), 0, maximum), whole(key, pair.get(1), 0, maximum));
        if (days.most < days.least) {
            throw invalid(key + " 的最多小于最少");
        }
        return days;
    }

    <E extends Enum<E>> E choice(String key, Class<E> type) {
        return choice(key, text(key), type);
    }

    <E extends Enum<E>> E choice(String key, Class<E> type, E absent) {
        return has(key) ? choice(key, type) : absent;
    }

    List<Fields> list(String key) {
        if (!has(key)) {
            return List.of();
        }
        var entries = new ArrayList<Fields>();
        for (JsonElement entry : array(key)) {
            entries.add(of(source + " 的 " + key + "[" + entries.size() + "]", entry));
        }
        return entries;
    }

    IllegalArgumentException invalid(String detail) {
        return new IllegalArgumentException(source + "：" + detail);
    }

    private JsonArray array(String key) {
        if (!has(key) || !json.get(key).isJsonArray()) {
            throw invalid(key + " 要写成列表");
        }
        return json.getAsJsonArray(key);
    }

    private JsonElement primitive(String key) {
        if (!json.get(key).isJsonPrimitive()) {
            throw invalid(key + " 不能是对象或列表");
        }
        return json.get(key);
    }

    private int whole(String key, JsonElement value, int minimum, int maximum) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw invalid(key + " 要写整数");
        }
        double number = value.getAsDouble();
        if (number != Math.rint(number) || number < minimum || number > maximum) {
            throw invalid(key + " 要写 " + minimum + " 到 " + maximum + " 的整数：" + value);
        }
        return (int) number;
    }

    private <E extends Enum<E>> E choice(String key, String value, Class<E> type) {
        for (E option : type.getEnumConstants()) {
            if (option.name().toLowerCase(Locale.ROOT).equals(value)) {
                return option;
            }
        }
        throw invalid(key + " 不认识 " + value);
    }
}
