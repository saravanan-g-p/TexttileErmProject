package com.saravanan.erp.platform.id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class UuidV7Test {

    @Test
    void setsVersionSevenAndRfcVariantAndEmbedsTheTimestamp() {
        long millis = Instant.parse("2026-11-28T10:00:00Z").toEpochMilli();
        UuidV7 generator = new UuidV7(Clock.fixed(Instant.ofEpochMilli(millis), ZoneOffset.UTC), new SecureRandom());

        UUID id = generator.next();

        assertThat(id.version()).isEqualTo(7);
        assertThat(id.variant()).isEqualTo(2);
        assertThat(UuidV7.timestampMillis(id)).isEqualTo(millis);
    }

    @Test
    void staysStrictlyIncreasingWithinOneMillisecondAndAcrossCounterOverflow() {
        UuidV7 generator = new UuidV7(Clock.fixed(Instant.parse("2026-11-28T10:00:00Z"), ZoneOffset.UTC), new SecureRandom());

        List<UUID> ids = new ArrayList<>();
        // More ids than the 12-bit counter holds, so the generator must advance the timestamp.
        for (int i = 0; i < 10_000; i++) {
            ids.add(generator.next());
        }

        assertThat(ids).isSortedAccordingTo(UuidV7Test::compareUnsigned);
        assertThat(new HashSet<>(ids)).hasSize(ids.size());
    }

    @Test
    void neverGoesBackwardsWhenTheClockSteps() {
        AtomicLong now = new AtomicLong(Instant.parse("2026-11-28T10:00:00Z").toEpochMilli());
        Clock steppingClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(now.get());
            }
        };
        UuidV7 generator = new UuidV7(steppingClock, new SecureRandom());

        UUID before = generator.next();
        now.addAndGet(-5_000);
        UUID after = generator.next();

        assertThat(compareUnsigned(after, before)).isPositive();
    }

    @Test
    void sortsByTimeAcrossMilliseconds() {
        AtomicLong now = new AtomicLong(1_000_000L);
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(now.getAndIncrement());
            }
        };
        UuidV7 generator = new UuidV7(clock, new SecureRandom());

        UUID first = generator.next();
        UUID second = generator.next();

        assertThat(UuidV7.timestampMillis(second)).isGreaterThan(UuidV7.timestampMillis(first));
        assertThat(compareUnsigned(second, first)).isPositive();
    }

    @Test
    void producesUniqueIdsUnderConcurrency() throws Exception {
        Set<UUID> seen = ConcurrentHashMap.newKeySet();
        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (int t = 0; t < 8; t++) {
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < 5_000; i++) {
                        seen.add(UuidV7.generate());
                    }
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        }
        assertThat(seen).hasSize(40_000);
    }

    @Test
    void rejectsTimestampReadOfOtherVersions() {
        assertThatThrownBy(() -> UuidV7.timestampMillis(UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void byteOrderMatchesTheCanonicalStringSoBinaryKeysSortByTime() {
        List<UUID> ids = new ArrayList<>();
        UuidV7 generator = new UuidV7(Clock.systemUTC(), new SecureRandom());
        for (int i = 0; i < 100; i++) {
            ids.add(generator.next());
        }
        List<String> hex = new ArrayList<>();
        for (UUID id : ids) {
            hex.add(java.util.HexFormat.of().formatHex(UuidBytes.toBytes(id)));
        }
        List<String> sorted = new ArrayList<>(hex);
        Collections.sort(sorted);
        assertThat(hex).isEqualTo(sorted);
    }

    /** UUID.compareTo compares signed longs; database BINARY(16) ordering is unsigned. */
    private static int compareUnsigned(UUID a, UUID b) {
        int high = Long.compareUnsigned(a.getMostSignificantBits(), b.getMostSignificantBits());
        return high != 0 ? high : Long.compareUnsigned(a.getLeastSignificantBits(), b.getLeastSignificantBits());
    }
}
