import { defineConfig, devices } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

/** The demo password is generated into the git-ignored .env by `make env`; it is never written in the repo. */
function envValue(name: string): string {
  try {
    const line = readFileSync(resolve(process.cwd(), '..', '.env'), 'utf8').split('\n').find((l) => l.startsWith(`${name}=`));
    return line ? line.slice(name.length + 1).trim() : '';
  } catch {
    return '';
  }
}
process.env['NEXTBANK_DEMO_PASSWORD'] ??= envValue('NEXTBANK_DEMO_PASSWORD');

export default defineConfig({
  testDir: 'e2e',
  fullyParallel: false,
  workers: 1,
  timeout: 120_000,
  expect: { timeout: 20_000 },
  reporter: [['list']],
  use: { baseURL: 'http://127.0.0.1:4200', trace: 'retain-on-failure', screenshot: 'only-on-failure' },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: { command: 'npm start', url: 'http://127.0.0.1:4200', reuseExistingServer: true, timeout: 180_000 },
});
