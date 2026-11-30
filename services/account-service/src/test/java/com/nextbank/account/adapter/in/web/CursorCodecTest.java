package com.nextbank.account.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.account.application.EntryCursor;
import com.nextbank.account.application.InvalidPageRequestException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CursorCodecTest {

    @Test
    void roundTripsWithMicrosecondPrecision() {
        EntryCursor cursor = new EntryCursor(Instant.parse("2026-11-30T10:15:30.123456Z"), UUID.randomUUID());
        assertThat(CursorCodec.decode(CursorCodec.encode(cursor))).isEqualTo(cursor);
    }

    @Test
    void blankMeansFirstPage() {
        assertThat(CursorCodec.decode(null)).isNull();
        assertThat(CursorCodec.decode("  ")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-base64!!", "YWJj", "MTIzfG5vdC1hLXV1aWQ", "e30"})
    void garbageIsRejectedAsInvalidPageRequest(String garbage) {
        assertThatThrownBy(() -> CursorCodec.decode(garbage)).isInstanceOf(InvalidPageRequestException.class);
    }
}
