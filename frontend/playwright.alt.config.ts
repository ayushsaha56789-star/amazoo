import { defineConfig } from '@playwright/test';

const onServer = !!process.env['CI'];

const phone = { viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true };
const laptop = { viewport: { width: 1280, height: 800 } };
/**
 * Tests that change what shoppers see, such as a product that is on sale for a moment, wait until the shop's own
 * tests are done, as those count what they see. Alone they run with --no-deps, or else all other tests run first.
 */
const changesTheShop = /catalogue\.spec\.ts$/;

/** Tests the whole shop in a real browser: the database, the server and both websites together. */
export default defineConfig({
  testDir: 'e2e-alt',
  forbidOnly: onServer,
  retries: onServer ? 1 : 0,
  workers: 3,
  // 'github' puts every failure on the run itself, where it can be read without signing in
  reporter: onServer ? [['list'], ['github'], ['html', { open: 'never' }]] : 'list',
  use: {
    channel: 'chrome',
    // a computer without a graphics card, as on GitHub, draws the 3D models with the processor, which Chrome allows only
    // when asked
    launchOptions: { args: ['--enable-unsafe-swiftshader'] },
    baseURL: 'http://localhost:4250',
    locale: 'en-IN',
    timezoneId: 'Asia/Kolkata',
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
  },
  projects: [
    { name: 'phone', use: phone, testIgnore: changesTheShop },
    { name: 'laptop', use: laptop, testIgnore: changesTheShop },
    { name: 'phone, after the shop', use: phone, testMatch: changesTheShop, dependencies: ['phone', 'laptop'] },
    { name: 'laptop, after the shop', use: laptop, testMatch: changesTheShop, dependencies: ['phone', 'laptop'] },
  ],
  webServer: {
    // the search reads only the words, the same on every computer
    command: 'node ../infra/local/start.mjs --no-browser --no-meaning',
    url: 'http://localhost:4250/',
    reuseExistingServer: !onServer,
    timeout: 900_000,
  },
});
