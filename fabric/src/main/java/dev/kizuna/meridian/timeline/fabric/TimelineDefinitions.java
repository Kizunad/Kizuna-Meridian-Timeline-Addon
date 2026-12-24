package dev.kizuna.meridian.timeline.fabric;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.kizuna.meridian.timeline.server.Catalog;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.server.packs.resources.ResourceManager;

/** 各仓数据包里的登记：{@code data/<仓>/meridian_timeline/deed/} 和 {@code …/event/}。开服和 /reload 时读。 */
final class TimelineDefinitions {
    private static final String ROOT = "meridian_timeline/";
    private static final String SUFFIX = ".json";
    private static Catalog catalog = Catalog.empty();

    private TimelineDefinitions() { }

    static Catalog catalog() {
        return catalog;
    }

    /** 整套读完、核对过才换上；有一份写错就抛，原来那套不动。 */
    static void load(ResourceManager resources) {
        catalog = Catalog.of(read(resources, "deed"), read(resources, "event"), Timeline.scenes());
    }

    private static Map<String, JsonElement> read(ResourceManager resources, String kind) {
        String directory = ROOT + kind;
        var files = new TreeMap<String, JsonElement>();
        resources.listResources(directory, path -> path.getPath().endsWith(SUFFIX)).forEach((file, resource) -> {
            String path = file.getPath();
            String name = path.substring(directory.length() + 1, path.length() - SUFFIX.length());
            try (Reader reader = resource.openAsReader()) {
                files.put(file.getNamespace() + ":" + name, JsonParser.parseReader(reader));
            } catch (IOException failure) {
                throw new UncheckedIOException("读不了时间线登记 " + file, failure);
            } catch (JsonParseException broken) {
                throw new IllegalArgumentException("时间线登记 " + file + " 不是合法的 JSON", broken);
            }
        });
        return files;
    }
}
