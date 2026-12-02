import { TestBed } from '@angular/core/testing';

import { Overview } from './overview';

describe('the overview', () => {
  afterEach(() => vi.restoreAllMocks());

  it('says so when the server cannot be reached', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('no connection'));
    const page = TestBed.createComponent(Overview);
    await page.whenStable();
    expect(page.nativeElement.textContent).toContain('The server cannot be reached.');
  });
});
