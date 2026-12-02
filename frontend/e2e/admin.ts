import { createHmac } from 'node:crypto';

import { expect, type Page } from '@playwright/test';

/** The admin website, next to the shop. */
export const ADMIN = 'http://localhost:4201';

/** Signs in as the sample owner: the server allows that only on a laptop, without a password. */
export async function asSampleOwner(page: Page): Promise<void> {
  // the first question hands out the safety key that every change has to send back
  await page.request.get(`${ADMIN}/api/staff/me`);
  const key = (await page.context().cookies(ADMIN)).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
  const answer = await page.request.post(`${ADMIN}/api/staff/sample`, {
    headers: { 'x-xsrf-token': decodeURIComponent(key) },
  });
  expect(answer.ok(), await answer.text()).toBe(true);
}

const LETTERS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';

/** The 6 digits that an app for codes shows now for these letters, as RFC 6238 counts them. */
export function codeFor(letters: string, step = Math.floor(Date.now() / 30_000)): string {
  const bits = [...letters.replace(/[\s=]/g, '').toUpperCase()]
    .map((c) => LETTERS.indexOf(c).toString(2).padStart(5, '0'))
    .join('');
  const secret = Buffer.from((bits.match(/.{8}/g) ?? []).map((b) => parseInt(b, 2)));
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(step));
  const hash = createHmac('sha1', secret).update(counter).digest();
  const at = hash[hash.length - 1] & 0xf;
  return String((hash.readUInt32BE(at) & 0x7fffffff) % 1_000_000).padStart(6, '0');
}
