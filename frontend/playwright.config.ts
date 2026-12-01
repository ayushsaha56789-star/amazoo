import { defineConfig } from '@playwright/test';

const onServer = !!process.env['CI'];

/** Tests the whole shop in a real browser: the database, the server and both websites together. */
export default defineConfig({
  testDir: 'e2e',
  forbidOnly: onServer,
  retries: onServer ? 1 : 0,
  workers: onServer ? 2 : 3,
  // 'github' puts every failure on the run itself, where it can be read without signing in
  reporter: onServer ? [['list'], ['github'], ['html', { open: 'never' }]] : 'list',
  use: {
    channel: 'chrome',
    baseURL: 'http://localhost:4200',
    locale: 'en-IN',
    timezoneId: 'Asia/Kolkata',
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
  },
  projects: [
    { name: 'phone', use: { viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true } },
    { name: 'laptop', use: { viewport: { width: 1280, height: 800 } } },
  ],
  webServer: {
    command: 'node ../infra/local/start.mjs --no-browser',
    url: 'http://localhost:4200/',
    reuseExistingServer: !onServer,
    timeout: 900_000,
  },
});
