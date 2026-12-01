import AxeBuilder from '@axe-core/playwright';
import { expect, type Page, test as base } from '@playwright/test';

/** Every test also fails when the browser reports a mistake that the test did not expect. */
export const test = base.extend<{ expected: RegExp; clean: void }>({
  expected: [/^$/, { option: true }],
  clean: [
    async ({ page, expected }, use) => {
      const mistakes: string[] = [];
      page.on('pageerror', (e) => mistakes.push(String(e)));
      page.on('console', (m) => ['error', 'warning'].includes(m.type()) && mistakes.push(m.text()));
      await use();
      expect(mistakes.filter((m) => !expected.test(m))).toEqual([]);
    },
    { auto: true },
  ],
});

export { expect };

/** Opens a page and waits until it answers to taps. */
export async function open(page: Page, path: string): Promise<void> {
  await page.goto(path, { waitUntil: 'networkidle' });
}

export const heading = (page: Page) => page.getByRole('heading', { level: 1 });

/** The rules of WCAG 2.2, levels A and AA, as far as a program can check them. */
export async function usableByEverybody(page: Page): Promise<void> {
  // a colour that is still fading in would be measured as too pale
  await page.waitForFunction(() => document.getAnimations().every((a) => a.playState !== 'running'));
  const { violations } = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  expect(violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(' | ')}`)).toEqual([]);
}

/** Everything that can be pressed is at least 44 pixels wide and high. */
export async function bigEnoughToPress(page: Page): Promise<void> {
  const small = await page.evaluate(() =>
    [...document.querySelectorAll<HTMLElement>('a[href], button, input, select, textarea, summary')]
      .filter((e) => e.checkVisibility() && !e.closest('.skip'))
      .filter((e) => !(e instanceof HTMLInputElement && e.type === 'hidden'))
      .map((e) => ({ e, box: (e.closest('label') ?? e).getBoundingClientRect() }))
      .filter(({ box }) => box.width && Math.min(box.width, box.height) < 43.9)
      .map(({ e, box }) => `${e.outerHTML.slice(0, 80)} ${Math.round(box.width)}x${Math.round(box.height)}`),
  );
  expect(small).toEqual([]);
}

/** Nothing is cut off at the side and nobody has to scroll sideways. */
export async function fitsTheScreen(page: Page): Promise<void> {
  const tooWide = await page.evaluate(() => {
    const { scrollWidth, clientWidth } = document.documentElement;
    return scrollWidth - clientWidth;
  });
  expect(tooWide).toBeLessThanOrEqual(0);
}
