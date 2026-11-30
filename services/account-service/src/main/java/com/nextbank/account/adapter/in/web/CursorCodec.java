package com.nextbank.account.adapter.in.web;

import com.nextbank.account.application.EntryCursor;
import com.nextbank.account.application.InvalidPageRequestException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/** Opaque cursor: base64url("epochSecond.nano|entryId"). Clients must not parse it. */
final class CursorCodec {

    private CursorCodec() {}

    static String encode(EntryCursor c) {
        String raw = c.createdAt().getEpochSecond() + "." + c.createdAt().getNano() + "|" + c.entryId();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    static EntryCursor decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = raw.split("\\|", 2);
            String[] time = parts[0].split("\\.", 2);
            return new EntryCursor(Instant.ofEpochSecond(Long.parseLong(time[0]), Long.parseLong(time[1])),
                    UUID.fromString(parts[1]));
        } catch (RuntimeException e) {
            throw new InvalidPageRequestException("cursor is not valid");
        }
    }
}
