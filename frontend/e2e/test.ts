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

type Watched = Window & { moving: string[] };

/** Remembers everything that moves from now on. */
export async function watchMovement(page: Page): Promise<void> {
  await page.evaluate(() => {
    const moving: string[] = ((window as unknown as Watched).moving = []);
    const look = () => {
      for (const a of document.getAnimations()) {
        const effect = a.effect as KeyframeEffect;
        const { duration } = effect.getComputedTiming();
        if (Number(duration) > 10) moving.push(`${effect.pseudoElement ?? effect.target?.tagName} ${duration}`);
      }
      requestAnimationFrame(look);
    };
    look();
  });
}

export const seenMoving = (page: Page) => page.evaluate(() => [...new Set((window as unknown as Watched).moving)]);

/**
 * Waits until nothing moves any more, except what never stops: the bar of a video that plays, what repeats forever
 * on purpose (the soft lights behind the shop, the light behind the staff door, the dot that says the server runs),
 * and what moves only as the page scrolls (the cards rising into their place), which is still while nobody scrolls.
 * The message bar is a ".bar" too, but it is waited for: while it fades in, its words would be measured too pale.
 */
export const stillness = (page: Page) =>
  page.waitForFunction(() =>
    document.getAnimations().every((a) => {
      const effect = a.effect as KeyframeEffect;
      return (
        a.playState !== 'running' ||
        !(a.timeline instanceof DocumentTimeline) ||
        effect.getComputedTiming().iterations === Infinity ||
        effect.target?.closest('shop-reel .bar')
      );
    }),
  );

/** The rules of WCAG 2.2, levels A and AA, as far as a program can check them. */
export async function usableByEverybody(page: Page): Promise<void> {
  // a colour that is still fading in would be measured as too pale
  await stillness(page);
  const { violations } = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  const found: string[] = [];
  for (const v of violations) {
    const nodes: string[] = [];
    for (const n of v.nodes) {
      const [only, ...more] = n.target;
      const again = v.id === 'target-size' && typeof only === 'string' && !more.length;
      if (!again || !(await bigEnoughInTheMiddle(page, only))) nodes.push(n.target.join(' '));
    }
    if (nodes.length) found.push(`${v.id}: ${nodes.join(' | ')}`);
  }
  expect(found).toEqual([]);
}

/**
 * The page moves under the shop's top bar, so a box or button half under it at this moment is pressed after a little
 * scroll, and the buttons of the bar may leave no room beside them when the letters of a system are wider. Such a one
 * is measured again in the middle of the screen, where it is pressed; what is too small or covered there still counts.
 */
async function bigEnoughInTheMiddle(page: Page, selector: string): Promise<boolean> {
  const was = await page.evaluate((s) => {
    const at = { left: scrollX, top: scrollY };
    document.querySelector(s)?.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
    return at;
  }, selector);
  try {
    const { violations } = await new AxeBuilder({ page }).include(selector).withRules(['target-size']).analyze();
    return !violations.length;
  } finally {
    await page.evaluate((at) => scrollTo({ ...at, behavior: 'instant' }), was);
  }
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

/** Nothing is cut off at the side and nobody has to scroll sideways. Rows that slide are meant to be longer. */
export async function fitsTheScreen(page: Page): Promise<void> {
  const tooWide = await page.evaluate(() => {
    const { body, documentElement: root } = document;
    const room = root.getBoundingClientRect().width;
    const slides = (e: Element | null): boolean =>
      !!e && e !== body && (getComputedStyle(e).overflowX !== 'visible' || slides(e.parentElement));
    const out = [...body.querySelectorAll<HTMLElement>('*')]
      .filter((e) => e.checkVisibility() && !e.matches('.unseen, .skip') && !slides(e.parentElement))
      .map((e) => ({ e, right: e.getBoundingClientRect().right }))
      .filter(({ right }) => right > room + 0.5)
      .map(({ e, right }) => `${e.tagName.toLowerCase()}.${e.className} ends at ${Math.round(right)} of ${room}`);
    if (root.scrollWidth > Math.ceil(room)) out.unshift(`the page is ${root.scrollWidth} wide`);
    return out.length ? [`${location.pathname}${location.search} at ${innerWidth}`, ...out.slice(0, 8)] : [];
  });
  expect(tooWide).toEqual([]);
}

/** Letters as wide as any system has them, and the distances that WCAG 1.4.12 lets everybody set. */
export async function wideLetters(page: Page): Promise<void> {
  await page.addStyleTag({
    content: `* { font-family: Verdana, 'DejaVu Sans' !important; line-height: 1.5 !important;
      letter-spacing: 0.12em !important; word-spacing: 0.16em !important }`,
  });
}
