package dev.kizuna.meridian.timeline.server;

import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Place;

/** 两处地方算不算一处。 */
final class Places {
    private static final long NEAR = 256;

    private Places() { }

    /** 同一个聚落；有一边没有聚落时看水平距离。 */
    static boolean same(Place one, Place other) {
        boolean settled = !one.getSettlement().isEmpty() && !other.getSettlement().isEmpty();
        if (settled) {
            return one.getSettlement().equals(other.getSettlement());
        }
        return within(one, other, NEAR);
    }

    static boolean within(Place one, Place other, long radius) {
        if (one.getDimension().isEmpty() || !one.getDimension().equals(other.getDimension())) {
            return false;
        }
        long x = (long) one.getX() - other.getX();
        long z = (long) one.getZ() - other.getZ();
        return x * x + z * z <= radius * radius;
    }
}
