import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { Me } from 'ui';

import { App } from './app';
import { Staff } from './core/staff';

const someone = (roles: Me['roles']): Me => ({
  stage: 'IN',
  name: 'Asha',
  email: 'asha@example.in',
  roles,
  spares: 8,
  first: false,
  sample: false,
});

/** The names in the menu, for whoever is signed in. */
async function menu(me: Me | null): Promise<string[]> {
  TestBed.configureTestingModule({ providers: [provideRouter([])] });
  if (me) TestBed.inject(Staff).took(me);
  const frame = TestBed.createComponent(App);
  await frame.whenStable();
  return [...(frame.nativeElement as HTMLElement).querySelectorAll('nav a')].map((a) => a.textContent?.trim() ?? '');
}

describe('the frame', () => {
  it('shows no menu before signing in', async () => {
    expect(await menu(null)).toEqual([]);
  });

  it('shows owners the staff, the log and the problems', async () => {
    expect(await menu(someone(['OWNER']))).toEqual(
      expect.arrayContaining(['Overview', 'Staff', 'Log', 'Problems']),
    );
  });

  it('keeps the staff, the log and the problems from the others', async () => {
    const shown = await menu(someone(['PRODUCTS', 'PRICES']));
    expect(shown).toContain('Overview');
    expect(shown).not.toContain('Staff');
    expect(shown).not.toContain('Log');
    expect(shown).not.toContain('Problems');
  });
});
