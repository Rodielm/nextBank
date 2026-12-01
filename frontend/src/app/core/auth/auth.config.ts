import { AuthConfig } from 'angular-oauth2-oidc';

/**
 * Authorization Code + PKCE (S256) against the realm's PUBLIC client `nextbank-web`: no client secret exists in the
 * browser, and the password grant is not used. The issuer is the local Keycloak; in AWS it would be Cognito/Keycloak
 * behind TLS.
 */
const issuer = 'http://127.0.0.1:8180/realms/nextbank';
const loopback = ['127.0.0.1', 'localhost', '[::1]'].includes(new URL(issuer).hostname);

export const authConfig: AuthConfig = {
  issuer,
  clientId: 'nextbank-web',
  redirectUri: window.location.origin + '/',
  responseType: 'code',
  scope: 'openid profile',
  // TLS is mandatory for any issuer that is not on this machine (the library itself only trusts the name 'localhost').
  requireHttps: !loopback,
  strictDiscoveryDocumentValidation: true,
  clearHashAfterLogin: true,
  showDebugInformation: false,
};
