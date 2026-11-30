package com.nextbank.transfer;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.UUID;

/** One shared fake Account Service for all integration tests of this module. */
final class LedgerStub {

    static final String PATH = "/internal/v1/ledger/transfers";
    static final WireMockServer SERVER = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        SERVER.start();
        Runtime.getRuntime().addShutdownHook(new Thread(SERVER::stop));
    }

    private LedgerStub() {}

    static void reset() {
        SERVER.resetAll();
    }

    static void executes(UUID ledgerTransactionId) {
        reply(201, "application/json", "{\"transactionId\":\"" + ledgerTransactionId + "\"}");
    }

    static void replays(UUID ledgerTransactionId) {
        reply(200, "application/json", "{\"transactionId\":\"" + ledgerTransactionId + "\"}");
    }

    static void refuses(int status, String problemSlug) {
        reply(status, "application/problem+json", "{\"type\":\"urn:nextbank:problem:" + problemSlug + "\"}");
    }

    static void failsWith(int status) {
        reply(status, "application/json", "{}");
    }

    private static void reply(int status, String contentType, String body) {
        SERVER.resetMappings();
        SERVER.stubFor(post(urlEqualTo(PATH)).willReturn(
                aResponse().withStatus(status).withHeader("Content-Type", contentType).withBody(body)));
    }
}
