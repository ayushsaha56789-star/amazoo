import { inject, Service } from '@angular/core';
import type { MyReview, MyReviews, ReviewForm, ReviewsPage, ReviewStart, SellerToRate } from 'ui';

import { API_BASE, Refused } from './api';
import { Wrong } from './orders';
import { injectWords, w } from '../words/t';

const PATIENCE = 15_000;
/** A photo may take a while on a slow mobile connection. */
const PHOTO_PATIENCE = 90_000;
/** The longest side of a photo as the browser sends it: sharp on any screen, and quick to send. */
const LONGEST_SIDE = 2048;

/**
 * Reviews from real buyers. Everybody reads the shown reviews of a product; the first page of them comes with the page
 * of the product. What the account wrote is kept with the account, so every question about it goes to the server.
 */
@Service()
export class Reviews {
  private readonly words = injectWords();

  private readonly base = inject(API_BASE);

  /** A page of the shown reviews of a product, newest first; with stars, only those with so many. */
  shown(slug: string, stars: number | null, page: number, abort?: AbortSignal): Promise<ReviewsPage> {
    const asked = new URLSearchParams();
    if (stars) asked.set('stars', String(stars));
    if (page > 1) asked.set('page', String(page));
    const query = asked.size ? `?${asked}` : '';
    const at = `/api/shop/products/${encodeURIComponent(slug)}/reviews${query}`;
    return this.ask('GET', at, undefined, PATIENCE, abort);
  }

  /** The reviews of the account, and what it received and has not reviewed yet; nothing for a guest. */
  mine(): Promise<MyReviews> {
    return this.ask('GET', '/api/shop/reviews');
  }

  /** Everything to write the review of a product, or change it. */
  start(slug: string): Promise<ReviewStart> {
    return this.ask('GET', this.path(slug));
  }

  /** Writes the review, or changes it: it waits for a person of the shop again. */
  write(slug: string, form: ReviewForm): Promise<MyReview> {
    return this.ask('PUT', this.path(slug), form);
  }

  /** Deletes the review with its photos. */
  delete(slug: string): Promise<MyReviews> {
    return this.ask('DELETE', this.path(slug));
  }

  /** Adds a photo to the review, made smaller first when it is large. */
  async addPhoto(slug: string, file: Blob): Promise<MyReview> {
    return this.ask('POST', `${this.path(slug)}/photos`, await smaller(file), PHOTO_PATIENCE);
  }

  /** Takes a photo away from the review. */
  removePhoto(slug: string, photo: string): Promise<MyReview> {
    return this.ask('DELETE', `${this.path(slug)}/photos/${encodeURIComponent(photo)}`);
  }

  /** The other sellers the account received something from, with its stars for them; nothing for a guest. */
  sellersToRate(): Promise<SellerToRate[]> {
    return this.ask('GET', '/api/shop/ratings');
  }

  /** Rates the seller with 1 to 5 stars, or changes the stars. */
  rateSeller(seller: number, stars: number): Promise<SellerToRate> {
    return this.ask('PUT', `/api/shop/ratings/${seller}`, { stars });
  }

  /** Takes the rating of the seller back. */
  unrateSeller(seller: number): Promise<SellerToRate[]> {
    return this.ask('DELETE', `/api/shop/ratings/${seller}`);
  }

  private path(slug: string): string {
    return `/api/shop/reviews/${encodeURIComponent(slug)}`;
  }

  private async ask<T>(
    method: string,
    path: string,
    body?: unknown,
    patience = PATIENCE,
    abort?: AbortSignal,
  ): Promise<T> {
    const photo = body instanceof Blob;
    const late = AbortSignal.timeout(patience);
    let response: Response;
    try {
      response = await fetch(this.base + path, {
        method,
        headers: {
          accept: 'application/json',
          ...(body === undefined ? {} : { 'content-type': photo ? body.type : 'application/json' }),
        },
        body: body === undefined ? undefined : photo ? body : JSON.stringify(body),
        cache: 'no-store',
        signal: abort ? AbortSignal.any([abort, late]) : late,
      });
    } catch {
      throw new Refused(0, this.words.t('We cannot reach the shop. Check your connection and try again.'));
    }
    if (response.ok) return response.json();
    if (response.status === 413) throw new Wrong(413, this.words.t('This photo is too large. Please choose a smaller one.'), {});
    const problem: { detail?: string; fields?: Record<string, string> } = await response.json().catch(() => ({}));
    throw new Wrong(response.status, problem.detail ? this.words.tx(problem.detail) : this.words.t('That did not work. Please try again.'), this.words.txEach(problem.fields ?? {}));
  }
}

/**
 * The photo as the browser sends it: turned the way the camera held it, at most 2048 pixels on its longest side, as a
 * JPG. A photo that is small already goes as it is, so it loses nothing; the server checks the rest.
 */
async function smaller(file: Blob): Promise<Blob> {
  let bitmap: ImageBitmap;
  try {
    bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' });
  } catch {
    throw new Wrong(415, w('This photo cannot be read here. Please choose a JPG, PNG or WebP photo.'), {});
  }
  try {
    const { width, height } = bitmap;
    const sendable = ['image/jpeg', 'image/png', 'image/webp'].includes(file.type);
    if (sendable && Math.max(width, height) <= LONGEST_SIDE) return file;
    const scale = Math.min(1, LONGEST_SIDE / Math.max(width, height));
    const canvas = document.createElement('canvas');
    canvas.width = Math.round(width * scale);
    canvas.height = Math.round(height * scale);
    const g = canvas.getContext('2d');
    if (!g) return file;
    // what is see-through in a PNG becomes white, not black
    g.fillStyle = '#fff';
    g.fillRect(0, 0, canvas.width, canvas.height);
    g.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
    const made = await new Promise<Blob | null>((done) => canvas.toBlob(done, 'image/jpeg', 0.88));
    return made ?? file;
  } finally {
    bitmap.close();
  }
}
