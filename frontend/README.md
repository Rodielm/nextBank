# nextBank web app

Angular 22 (standalone components, signals, strict templates). Educational: all money and customers are fictional.

```bash
npm ci                       # exact versions from package-lock.json
npm start                    # http://127.0.0.1:4200 (needs `make up` and the services running)
npm test -- --watch=false    # unit tests (Vitest)
npm run build                # production build
npx playwright install chromium && ../scripts/e2e-frontend.sh   # real-browser end-to-end test
```

## How it talks to the backend
- **One origin.** The dev server proxies `/api/v1/...` to the services (see `proxy.conf.json`), so the browser needs no
  CORS and the services expose nothing new. Only public routes are proxied; `/internal` never is. In AWS the same
  routing is done by CloudFront or an ALB with path rules.
- **Sign-in** is the Authorization Code flow with PKCE (S256) against the realm's public client `nextbank-web`. There
  is no client secret and no password form in this app.
- **Tokens** live in JS memory only (`core/auth/flow-storage.ts`); only the short-lived PKCE verifier and nonce of a
  login in progress use `sessionStorage`. A reload costs one near-instant redirect to Keycloak.
- The bearer token is added to calls to this app's own `/api/` **only** (never to another origin).

## What the UI is and is not
The UI hides what a role cannot use, but it is **not a security boundary**: every call is authorised again by the
server, and a token edited in the browser is simply refused there.

Money is always the server's decimal string: it is never converted to a JS number. Each transfer form keeps ONE
`Idempotency-Key` for as long as the user does not change it, so a double click or a retry cannot pay twice.

## Layout
`core/auth` sign-in, guards, interceptor · `core/api` typed client, models, problem handling · `features/*` screens
(customer: home, profile, accounts, transfers; operator: customers, customer accounts) · `shared` small pieces.
