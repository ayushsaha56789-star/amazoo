import { inject, Service } from '@angular/core';

import { Refused, Server } from '../core/server';

/** A video over a slow line takes a while. */
const PATIENCE = 600_000;
const TROUBLE = 'That did not work. Please try again.';
const AWAY = 'The server cannot be reached. Please check the connection and try again.';
const LARGE = 'This file is too large: at most 120 MB.';

/**
 * Sends a photo or a video with the fields of its form, and tells how much of it has gone. Like every other change it
 * carries the key from the cookie "XSRF-TOKEN", which only pages of this website can read.
 */
@Service()
export class Uploads {
  private readonly server = inject(Server);

  async send<T>(path: string, data: FormData, progress: (share: number) => void = () => undefined): Promise<T> {
    // the server hands out the key with its first answer
    if (!key()) await this.server.get('/api/staff/me');
    return new Promise<T>((resolve, reject) => {
      const x = new XMLHttpRequest();
      x.open('POST', path);
      x.responseType = 'json';
      x.timeout = PATIENCE;
      x.setRequestHeader('accept', 'application/json');
      x.setRequestHeader('x-xsrf-token', key());
      x.upload.onprogress = (e) => {
        if (e.lengthComputable) progress(e.loaded / e.total);
      };
      x.onload = () => {
        if (x.status >= 200 && x.status < 300) {
          resolve(x.response as T);
          return;
        }
        if (x.status === 401) this.server.gone.update((n) => n + 1);
        if (x.status === 413) {
          reject(new Refused(413, LARGE, { file: LARGE }));
          return;
        }
        const problem = (x.response ?? {}) as { detail?: string; fields?: Record<string, string> };
        reject(new Refused(x.status, problem.detail || TROUBLE, problem.fields ?? {}));
      };
      x.onerror = x.ontimeout = () => reject(new Refused(0, AWAY));
      x.send(data);
    });
  }
}

function key(): string {
  const found = /(?:^|;\s*)XSRF-TOKEN=([^;]*)/.exec(document.cookie)?.[1];
  return found ? decodeURIComponent(found) : '';
}
