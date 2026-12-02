import { TestBed } from '@angular/core/testing';

import { Refused, Server } from './server';

const answer = (status: number, body?: unknown): Response =>
  new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json' },
  });

const headersOf = (call: unknown[]): Record<string, string> => (call[1] as RequestInit).headers as Record<string, string>;

const forget = (): void => {
  document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
};

describe('talking with the server', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    forget();
  });

  it('sends the key from the cookie with every change', async () => {
    document.cookie = 'XSRF-TOKEN=k%2B1; path=/';
    const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(answer(204));
    expect(await TestBed.inject(Server).send('POST', '/api/staff/sign-out')).toBeUndefined();
    expect(headersOf(fetch.mock.calls[0])['x-xsrf-token']).toBe('k+1');
  });

  it('first fetches the key when there is none yet', async () => {
    forget();
    const fetch = vi.spyOn(globalThis, 'fetch').mockImplementation(async (path) => {
      if (path !== '/api/staff/me') return answer(204);
      document.cookie = 'XSRF-TOKEN=fresh; path=/';
      return answer(200, { stage: 'OUT' });
    });
    await TestBed.inject(Server).send('POST', '/api/staff/sign-out');
    expect(fetch.mock.calls.map(([path]) => path)).toEqual(['/api/staff/me', '/api/staff/sign-out']);
    expect(headersOf(fetch.mock.calls[1])['x-xsrf-token']).toBe('fresh');
  });

  it('hands on what the server says about each field', async () => {
    document.cookie = 'XSRF-TOKEN=k; path=/';
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      answer(422, { detail: 'Please check the marked fields.', fields: { email: 'Please fill this in.' } }),
    );
    const refused = await TestBed.inject(Server)
      .send('POST', '/api/admin/staff', { name: 'Asha' })
      .catch((e: unknown) => e);
    expect(refused).toBeInstanceOf(Refused);
    expect(refused).toMatchObject({ status: 422, message: 'Please check the marked fields.', fields: { email: 'Please fill this in.' } });
  });

  it('notices when the server no longer knows who this is', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(answer(401, { detail: 'Please sign in.' }));
    const server = TestBed.inject(Server);
    await expect(server.get('/api/admin/staff')).rejects.toThrow('Please sign in.');
    expect(server.gone()).toBe(1);
    // a wrong step of signing in is no reason to start over
    await expect(server.get('/api/staff/me')).rejects.toThrow();
    expect(server.gone()).toBe(1);
  });

  it('says so when the server cannot be reached', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'));
    const refused = await TestBed.inject(Server)
      .get('/api/shop')
      .catch((e: unknown) => e);
    expect(refused).toMatchObject({ status: 0 });
    expect((refused as Error).message).toContain('The server cannot be reached.');
  });
});
