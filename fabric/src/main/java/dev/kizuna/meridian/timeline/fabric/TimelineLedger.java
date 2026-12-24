package dev.kizuna.meridian.timeline.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Ledger;
import dev.kizuna.meridian.timeline.server.Book;
import java.nio.ByteBuffer;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * 一个世界一份的时间线账本，存在主世界的数据存储里。
 *
 * <p>存档读不出来（字节坏了，或版本比本模组新）时不换成空账本：原版会吞掉读档的异常、换一份新建的空数据，
 * 下一次存盘就把原来的盖掉。所以把读到的字节原样封存、存盘时原样写回，谁来用都拒绝并说明原因。</p>
 */
final class TimelineLedger extends SavedData {
    static final Codec<TimelineLedger> CODEC = RecordCodecBuilder.create(builder -> builder.group(
            Codec.BYTE_BUFFER.fieldOf("ledger").forGetter(TimelineLedger::encoded)
    ).apply(builder, TimelineLedger::decoded));
    private static final SavedDataType<TimelineLedger> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_timeline:ledger"), TimelineLedger::new, CODEC, null);
    private static final String UNREADABLE = "时间线账本读不出来（%s）。存档 data/meridian_timeline/ledger.dat 原样保留，"
            + "没有被改写：版本比模组新就换回新版本的模组；文件坏了就把它移走，做过的事从头记起。";

    /** 读到的内容；账本要等知道世界种子才建得起来。 */
    private final Ledger loaded;
    private final byte[] sealedBytes;
    private final String sealedReason;
    private Book book;

    private TimelineLedger() {
        this(Ledger.getDefaultInstance(), null, null);
    }

    private TimelineLedger(Ledger loaded, byte[] sealedBytes, String sealedReason) {
        this.loaded = loaded;
        this.sealedBytes = sealedBytes;
        this.sealedReason = sealedReason;
    }

    static TimelineLedger get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    /** 这个世界的账本；封存的在这里拒绝，存档不动。 */
    Book book(MinecraftServer server) {
        if (sealed()) {
            throw new IllegalStateException(String.format(UNREADABLE, sealedReason));
        }
        if (book == null) {
            book = new Book(TimelineFabric.settings(), server.overworld().getSeed(), loaded);
            book.use(TimelineDefinitions.catalog());
        }
        return book;
    }

    boolean sealed() {
        return sealedBytes != null;
    }

    private ByteBuffer encoded() {
        if (sealed()) {
            return ByteBuffer.wrap(sealedBytes.clone());
        }
        return ByteBuffer.wrap(Book.encode(book == null ? loaded : book.ledger()));
    }

    private static TimelineLedger decoded(ByteBuffer buffer) {
        // 不动传进来的缓冲的位置。
        byte[] bytes = new byte[buffer.remaining()];
        buffer.duplicate().get(bytes);
        try {
            return new TimelineLedger(Book.decode(bytes), null, null);
        } catch (IllegalStateException unreadable) {
            return new TimelineLedger(Ledger.getDefaultInstance(), bytes, unreadable.getMessage());
        }
    }
}
