import { Browser, BrowserContext, Page, expect, test } from '@playwright/test';
import { resolve } from 'node:path';

/**
 * The whole product through a REAL browser: Keycloak login (Authorization Code + PKCE), the Angular app, the dev proxy,
 * and the real account, transfer, customer and risk services. Needs `make up` and the services (scripts/e2e-frontend.sh).
 */
const PASSWORD = process.env['NEXTBANK_DEMO_PASSWORD'] ?? '';
const RUN = Date.now().toString(36);
/** `SCREENSHOTS=1` also saves the pictures used by the README into assets/screenshots (see scripts/e2e-frontend.sh). */
const SHOTS = process.env['SCREENSHOTS'] ? resolve(process.cwd(), '..', 'assets', 'screenshots') : '';

async function shot(page: Page, name: string): Promise<void> {
  if (SHOTS) {
    await page.screenshot({ path: `${SHOTS}/${name}.png` });
  }
}

async function signIn(browser: Browser, username: string): Promise<{ context: BrowserContext; page: Page }> {
  const context = await browser.newContext();
  const page = await context.newPage();
  await page.setViewportSize({ width: 1100, height: 720 });
  await page.goto('/');
  await expect(page.locator('#username')).toBeVisible();
  if (username === 'alice') {
    await shot(page, '01-sign-in');
  }
  await page.locator('#username').fill(username);
  await page.locator('#password').fill(PASSWORD);
  await page.locator('#kc-login').click();
  await expect(page.getByRole('heading', { name: new RegExp(`Welcome, ${username}`) })).toBeVisible();
  return { context, page };
}

async function accountIds(page: Page): Promise<string[]> {
  await page.goto('/accounts');
  await expect(page.getByRole('heading', { name: 'Accounts' })).toBeVisible();
  await page.waitForLoadState('networkidle');
  return page.locator('tbody tr td:first-child code').allTextContents();
}

async function openAccount(page: Page): Promise<string> {
  const before = await accountIds(page);
  await page.getByRole('button', { name: 'Open a new EUR account' }).click();
  await expect(page.locator('tbody tr')).toHaveCount(before.length + 1);
  const after = await page.locator('tbody tr td:first-child code').allTextContents();
  const created = after.filter((id) => !before.includes(id));
  expect(created).toHaveLength(1);
  return created[0].trim();
}

async function send(page: Page, from: string, to: string, amount: string): Promise<void> {
  await page.goto('/transfers/new');
  await page.getByLabel('From').selectOption(from);
  await page.getByLabel('To (account id)').fill(to);
  await page.getByLabel('Amount (EUR)').fill(amount);
  await page.getByRole('button', { name: 'Send' }).click();
  await expect(page.getByRole('heading', { name: 'Transfer', exact: true })).toBeVisible();
}

test.skip(!PASSWORD, 'NEXTBANK_DEMO_PASSWORD is missing: run `make env`');

test('a customer registers, an operator funds them, and money moves, is refused and is reviewed', async ({ browser }) => {
  const alice = await signIn(browser, 'alice');
  const bob = await signIn(browser, 'bob');
  const ops = await signIn(browser, 'ops');

  // --- profile
  await alice.page.goto('/profile');
  await alice.page.getByLabel('Full name').fill('Alice E2E');
  await alice.page.getByLabel('Email').fill(`alice.${RUN}@example.test`);
  await alice.page.getByRole('button', { name: /Register|Save/ }).click();
  await expect(alice.page.getByRole('status')).toContainText('Saved');

  // --- accounts
  const aliceAccount = await openAccount(alice.page);
  const bobAccount = await openAccount(bob.page);

  // --- the operator adds simulated money to alice's account (looked up through the customer list)
  await ops.page.goto('/admin/customers');
  await ops.page.getByRole('row', { name: new RegExp(`alice\\.${RUN}@example\\.test`) }).getByRole('link', { name: 'Accounts' }).click();
  const row = ops.page.getByRole('row').filter({ hasText: aliceAccount });
  await row.getByRole('button', { name: 'Add money' }).click();
  await ops.page.getByLabel('Amount (EUR)').fill('20000.00');
  await ops.page.getByRole('button', { name: 'Add money' }).last().click();
  await expect(ops.page.getByRole('row').filter({ hasText: aliceAccount })).toContainText('20000.00 EUR');
  await shot(ops.page, '05-operator-accounts');

  // --- a small transfer takes the plain path and completes
  await send(alice.page, aliceAccount, bobAccount, '25.00');
  await expect(alice.page.getByRole('status')).toContainText('Completed');

  // --- a large transfer is reserved, reviewed by risk and settled
  await send(alice.page, aliceAccount, bobAccount, '1500.00');
  await expect(alice.page.getByRole('status')).toContainText('Completed');
  await shot(alice.page, '03-transfer-completed');

  // --- balances moved exactly once
  await alice.page.goto(`/accounts/${aliceAccount}`);
  await expect(alice.page.locator('dl.summary')).toContainText('18475.00 EUR');
  await bob.page.goto(`/accounts/${bobAccount}`);
  await expect(bob.page.locator('dl.summary')).toContainText('1525.00 EUR');

  // --- risk refuses a transfer above its limit: the customer is told, and the money comes back
  await send(alice.page, aliceAccount, bobAccount, '10000.01');
  await expect(alice.page.getByRole('status')).toContainText('Failed');
  await expect(alice.page.getByRole('status')).toContainText('not approved by our security checks');
  await shot(alice.page, '04-transfer-refused');
  await alice.page.goto(`/accounts/${aliceAccount}`);
  await expect(alice.page.locator('dl.summary')).toContainText('18475.00 EUR');

  // --- not enough money
  await send(alice.page, aliceAccount, bobAccount, '19000.00');
  await expect(alice.page.getByRole('status')).toContainText('not enough available money');

  // --- the list shows what happened, newest first
  await alice.page.goto('/transfers');
  await expect(alice.page.locator('tbody tr').first()).toContainText('FAILED');
  await alice.page.goto('/');
  await expect(alice.page.getByRole('heading', { name: 'Your accounts' })).toBeVisible();
  await expect(alice.page.locator('.cards li').first()).toBeVisible();
  await shot(alice.page, '02-dashboard');

  // --- a customer cannot open operator screens (and the server would refuse the calls anyway)
  await alice.page.goto('/admin/customers');
  await expect(alice.page.getByRole('heading', { name: 'Not allowed' })).toBeVisible();

  // --- sign out
  await alice.page.goto('/');
  await alice.page.getByRole('button', { name: 'Sign out' }).click();
  await expect(alice.page.locator('#username')).toBeVisible();

  await Promise.all([alice.context.close(), bob.context.close(), ops.context.close()]);
});
