package com.nextbank.transfer.adapter.out.ledger;

import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;

/**
 * Client-credentials token for this service, cached by Spring Security until shortly before it expires and
 * refreshed automatically. It runs on worker threads (there is no user request), hence the service-based manager.
 */
public class OAuth2ServiceTokenProvider implements ServiceTokenProvider {

    private static final String PRINCIPAL = "transfer-service";

    private final OAuth2AuthorizedClientManager manager;
    private final OAuth2AuthorizedClientService clients;
    private final String registrationId;

    public OAuth2ServiceTokenProvider(OAuth2AuthorizedClientManager manager, OAuth2AuthorizedClientService clients,
            String registrationId) {
        this.manager = manager;
        this.clients = clients;
        this.registrationId = registrationId;
    }

    @Override
    public String token() {
        OAuth2AuthorizedClient client = manager.authorize(
                OAuth2AuthorizeRequest.withClientRegistrationId(registrationId).principal(PRINCIPAL).build());
        if (client == null) {
            throw new IllegalStateException("the identity provider issued no token for " + registrationId);
        }
        return client.getAccessToken().getTokenValue();
    }

    @Override
    public void invalidate() {
        clients.removeAuthorizedClient(registrationId, PRINCIPAL);
    }
}
