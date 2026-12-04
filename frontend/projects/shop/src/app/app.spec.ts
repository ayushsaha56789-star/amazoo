import { type UrlSegment } from '@angular/router';

import { goods, videos } from './app.routes';
import { placesFor } from './menu';

const parts = (path: string) => path.split('/').filter(Boolean).map((p) => ({ path: p })) as UrlSegment[];
const at = (path: string) => goods(parts(path));

describe('the page of the goods', () => {
  it('is the front page and every department', () => {
    expect(at('/')).not.toBeNull();
    expect(at('/c/kitchen')?.posParams?.['department'].path).toBe('kitchen');
  });

  it('is nothing else', () => {
    expect(at('/c')).toBeNull();
    expect(at('/p/lamp')).toBeNull();
    expect(at('/c/kitchen/more')).toBeNull();
  });
});

describe('the page of the videos', () => {
  it('is all videos and the video of every product', () => {
    expect(videos(parts('/videos'))?.posParams).toEqual({});
    expect(videos(parts('/videos/lamp'))?.posParams?.['film'].path).toBe('lamp');
  });

  it('is nothing else', () => {
    expect(videos(parts('/'))).toBeNull();
    expect(videos(parts('/video'))).toBeNull();
    expect(videos(parts('/videos/lamp/more'))).toBeNull();
  });
});

describe('the menu', () => {
  it('has the videos only while some product has a film', () => {
    expect(placesFor(true).map((p) => p.name)).toEqual(['Shop', 'Videos', 'Wishlist', 'Orders', 'Cart']);
    expect(placesFor(false).map((p) => p.name)).toEqual(['Shop', 'Wishlist', 'Orders', 'Cart']);
  });
});
