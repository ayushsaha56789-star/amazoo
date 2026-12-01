import { TestBed } from '@angular/core/testing';

import { App } from './app';

describe('the overview', () => {
  it('says so when the server cannot be reached', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('no connection'));
    const page = TestBed.createComponent(App);
    await page.whenStable();
    expect(page.nativeElement.textContent).toContain('The server cannot be reached.');
  });
});
