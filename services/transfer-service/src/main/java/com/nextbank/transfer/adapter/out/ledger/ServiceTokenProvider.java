package com.nextbank.transfer.adapter.out.ledger;

/** Supplies this service's own access token for calling the ledger (OAuth 2.0 client credentials). */
public interface ServiceTokenProvider {

    /** A valid bearer token. May hit the identity provider; throws if it is unreachable. */
    String token();

    /** Forget the cached token, e.g. after the ledger answered 401, so the next call fetches a fresh one. */
    void invalidate();

    /** The token for another client registration (e.g. "risk"). By default every registration shares {@link #token()}. */
    default String token(String registrationId) {
        return token();
    }

    /** Drops the cached token of another registration. */
    default void invalidate(String registrationId) {
        invalidate();
    }
}
