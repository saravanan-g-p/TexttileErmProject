package com.saravanan.erp.platform.id;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.UUID;

/**
 * Converts between {@link UUID} and the {@code BINARY(16)} column format used for every id.
 *
 * <p>Bytes are big-endian in the UUID's canonical order, so the time-ordered prefix of a UUIDv7 is also
 * the leading part of the stored key.
 */
public final class UuidBytes {

    /** The balance key used for untracked goods: 16 zero bytes (Phase 3, stock_unit_key). */
    public static final UUID NIL = new UUID(0L, 0L);

    private UuidBytes() {
    }

    public static byte[] toBytes(UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        return ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }

    public static UUID fromBytes(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length != 16) {
            throw new IllegalArgumentException("Expected 16 bytes, got " + bytes.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
