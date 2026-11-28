package com.saravanan.erp.platform.id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UuidBytesTest {

    @Test
    void roundTripsInCanonicalByteOrder() {
        UUID id = UUID.fromString("019acb2e-7f3a-7c11-8a4b-0123456789ab");

        byte[] bytes = UuidBytes.toBytes(id);

        assertThat(HexFormat.of().formatHex(bytes)).isEqualTo("019acb2e7f3a7c118a4b0123456789ab");
        assertThat(UuidBytes.fromBytes(bytes)).isEqualTo(id);
    }

    @Test
    void nilKeyIsSixteenZeroBytes() {
        assertThat(UuidBytes.toBytes(UuidBytes.NIL)).containsOnly((byte) 0).hasSize(16);
    }

    @Test
    void rejectsWrongLength() {
        assertThatThrownBy(() -> UuidBytes.fromBytes(new byte[15])).isInstanceOf(IllegalArgumentException.class);
    }
}
