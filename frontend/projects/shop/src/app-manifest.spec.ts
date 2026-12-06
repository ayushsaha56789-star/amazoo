import { manifest } from './app-manifest';

describe('the app of the shop', () => {
  it('is called by the name of the shop, under its icon too', () => {
    const app = manifest('Chai Corner');

    expect(app.name).toBe('Chai Corner');
    expect(app.short_name).toBe('Chai Corner');
  });

  it('opens at the first page, in a window of its own, and keeps to the shop', () => {
    const app = manifest('Shop');

    expect(app).toMatchObject({ id: '/', start_url: '/', scope: '/', display: 'standalone' });
  });

  it('has icons for computers and phones, and one a phone may cut to its own shape', () => {
    const icons = manifest('Shop').icons;

    expect(icons.filter((i) => i.purpose === 'any').map((i) => i.sizes)).toEqual(['192x192', '512x512']);
    expect(icons.filter((i) => i.purpose === 'maskable').map((i) => i.sizes)).toEqual(['512x512']);
    for (const icon of icons) {
      expect(icon.src).toMatch(/^\/icon-[a-z0-9]+\.png$/);
      expect(icon.type).toBe('image/png');
    }
  });

  it('opens on the colour of the page, so it does not flash white', () => {
    const app = manifest('Shop');

    expect(app.background_color).toBe('#f7f3ec');
    expect(app.theme_color).toBe('#f7f3ec');
  });
});
