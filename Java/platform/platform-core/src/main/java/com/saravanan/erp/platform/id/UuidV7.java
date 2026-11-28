package com.saravanan.erp.platform.id;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * Generates RFC 9562 version 7 UUIDs: a 48-bit Unix millisecond timestamp, followed by random bits.
 *
 * <p>The data design (Phase 3, Section 1) uses application-generated UUIDv7 primary keys stored as
 * {@code BINARY(16)}, so InnoDB inserts stay roughly sequential and ids are safe to publish in events.
 *
 * <p>Ids from one generator are strictly increasing, even within one millisecond and when the wall clock
 * steps backwards: the 12-bit {@code rand_a} field is used as a counter seeded with a random value
 * (RFC 9562, Section 6.2, method 1). If the counter overflows, the timestamp is advanced by one
 * millisecond, which the RFC allows. Thread safe.
 */
public final class UuidV7 {

    private static final UuidV7 SHARED = new UuidV7(Clock.systemUTC(), new SecureRandom());

    private static final long VERSION_7 = 0x7L << 12;
    private static final long VARIANT_RFC_9562 = 0x8000_0000_0000_0000L;
    private static final long RAND_B_MASK = 0x3FFF_FFFF_FFFF_FFFFL;
    private static final int COUNTER_MAX = 0xFFF;
    /** Counter seeds stay in the lower half so a burst within one millisecond has headroom before overflow. */
    private static final int COUNTER_SEED_BOUND = 0x800;
    private static final long MAX_TIMESTAMP = (1L << 48) - 1;

    private final Clock clock;
    private final RandomGenerator random;
    private long lastMillis = -1;
    private int counter;

    public UuidV7(Clock clock, RandomGenerator random) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.random = Objects.requireNonNull(random, "random");
    }

    /** Returns a new id from the process-wide generator. */
    public static UUID generate() {
        return SHARED.next();
    }

    public synchronized UUID next() {
        long now = clock.millis();
        if (now > lastMillis) {
            lastMillis = now;
            counter = random.nextInt(COUNTER_SEED_BOUND);
        } else if (counter < COUNTER_MAX) {
            counter++;
        } else {
            lastMillis++;
            counter = random.nextInt(COUNTER_SEED_BOUND);
        }
        if (lastMillis > MAX_TIMESTAMP) {
            throw new IllegalStateException("Timestamp does not fit the 48-bit UUIDv7 field: " + lastMillis);
        }
        long mostSignificant = (lastMillis << 16) | VERSION_7 | counter;
        long leastSignificant = (random.nextLong() & RAND_B_MASK) | VARIANT_RFC_9562;
        return new UUID(mostSignificant, leastSignificant);
    }

    /** Returns the Unix millisecond timestamp embedded in a version 7 UUID. */
    public static long timestampMillis(UUID uuid) {
        if (uuid.version() != 7) {
            throw new IllegalArgumentException("Not a version 7 UUID: " + uuid);
        }
        return uuid.getMostSignificantBits() >>> 16;
    }
}
