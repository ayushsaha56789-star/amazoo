import { TestBed } from '@angular/core/testing';

import { Qr } from './qr';

describe('the square code', () => {
  it('draws the text as black squares on white, with a name for screen readers', async () => {
    const square = TestBed.createComponent(Qr);
    square.componentRef.setInput('text', 'otpauth://totp/Shop:asha%40example.in?secret=JBSWY3DPEHPK3PXP');
    square.componentRef.setInput('label', 'Square code for the app');
    await square.whenStable();
    const svg = (square.nativeElement as HTMLElement).querySelector('svg');
    expect(svg?.getAttribute('role')).toBe('img');
    expect(svg?.getAttribute('aria-label')).toBe('Square code for the app');
    expect(svg?.querySelector('rect')?.getAttribute('fill')).toBe('#fff');
    // the wide white edge: the first dark square is 4 from the top and 4 from the left
    expect(svg?.querySelector('path')?.getAttribute('d')).toMatch(/^M4 4h1v1h-1z/);
  });
});
