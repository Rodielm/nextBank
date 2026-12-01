import { AuthConfig } from 'angular-oauth2-oidc';

/**
 * Authorization Code + PKCE (S256) against the realm's PUBLIC client `nextbank-web`: no client secret exists in the
 * browser, and the password grant is not used. The issuer is the local Keycloak; in AWS it would be Cognito/Keycloak
 * behind TLS, which is when `requireHttps` must be on (it only relaxes plain HTTP for loopback addresses).
 */
export const authConfig: AuthConfig = {
  issuer: 'http://127.0.0.1:8180/realms/nextbank',
  clientId: 'nextbank-web',
  redirectUri: window.location.origin + '/',
  responseType: 'code',
  scope: 'openid profile',
  requireHttps: 'remoteOnly',
  strictDiscoveryDocumentValidation: true,
  clearHashAfterLogin: true,
  showDebugInformation: false,
};
