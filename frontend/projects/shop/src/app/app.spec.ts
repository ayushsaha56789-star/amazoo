import { type UrlSegment } from '@angular/router';

import { goods } from './app.routes';

const at = (path: string) => goods(path.split('/').filter(Boolean).map((p) => ({ path: p })) as UrlSegment[]);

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
