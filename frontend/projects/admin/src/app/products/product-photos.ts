import { Component, computed, inject, input, output, signal } from '@angular/core';
import type { PhotoRow, PhotoText, ProductForm } from 'ui';
import { Messages, Photo } from 'ui';

import { Choice, type Option } from '../catalogue/fields';
import { Uploads } from '../catalogue/uploads';
import { mistake } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { PANEL } from '../core/panel';
import { Server } from '../core/server';
import { chosen, reordered, Shelf } from './shelf';

const LARGEST = 30 * 1024 * 1024;

/**
 * The photos of a product in their order: the first shows in lists. A photo of one colour shows when a shopper picks that
 * colour. Photos are added one at a time, and moved, changed or removed one at a time.
 */
@Component({
  selector: 'admin-product-photos',
  imports: [Photo, Field, Choice],
  template: `
    <p class="hint">
      The first photo shows in lists and at the top of the product. JPG, PNG or WebP, at least 600 pixels on each side.
    </p>
    @if (photos().length) {
      <ol class="grid" aria-label="Photos, in their order">
        @for (p of photos(); track p.id; let i = $index, first = $first, last = $last) {
          <li class="panel">
            <ui-photo [picture]="p.image" sizes="(min-width: 760px) 240px, 50vw" [quiet]="true" />
            @if (shelf.changing() === p.id) {
              <form class="form" novalidate (submit)="change($event, p)">
                <admin-field
                  label="What the photo shows"
                  name="alt"
                  [value]="p.alt"
                  [maxlength]="200"
                  [first]="true"
                  [error]="changing.at('alt')"
                />
                <admin-choice
                  label="Colour"
                  name="colour"
                  [options]="colours()"
                  [value]="p.colour"
                  [error]="changing.at('colour')"
                />
                @if (changing.general(); as said) {
                  <p class="err" role="alert">{{ said }}</p>
                }
                <div class="row">
                  <button class="btn p s" [disabled]="changing.busy()">Save</button>
                  <button class="btn s" type="button" (click)="shelf.close('ph-change-' + p.id)">Cancel</button>
                </div>
              </form>
            } @else if (shelf.removing() === p.id) {
              <p>Remove photo {{ i + 1 }}?</p>
              <div class="row">
                <button class="btn p s" type="button" id="photo-sure" [disabled]="shelf.busy()" (click)="remove(p)">
                  Yes, remove it
                </button>
                <button class="btn s" type="button" (click)="shelf.close('ph-remove-' + p.id)">Keep it</button>
              </div>
            } @else {
              <p class="what">
                <span>{{ p.alt }}</span>
                <span class="m">{{ p.colour || 'All colours' }}</span>
              </p>
              @if (mayChange()) {
                <div class="row">
                  <button
                    class="btn s"
                    type="button"
                    [id]="'ph-up-' + p.id"
                    [disabled]="first || shelf.busy()"
                    [attr.aria-label]="'Move photo ' + (i + 1) + ' earlier'"
                    (click)="move(p, -1)"
                  >
                    Earlier
                  </button>
                  <button
                    class="btn s"
                    type="button"
                    [id]="'ph-down-' + p.id"
                    [disabled]="last || shelf.busy()"
                    [attr.aria-label]="'Move photo ' + (i + 1) + ' later'"
                    (click)="move(p, 1)"
                  >
                    Later
                  </button>
                  <button
                    class="btn s"
                    type="button"
                    [id]="'ph-change-' + p.id"
                    [attr.aria-label]="'Change photo ' + (i + 1)"
                    (click)="open(p)"
                  >
                    Change
                  </button>
                  <button
                    class="btn s"
                    type="button"
                    [id]="'ph-remove-' + p.id"
                    [attr.aria-label]="'Remove photo ' + (i + 1)"
                    (click)="shelf.open(p.id, 'removing'); shelf.focus('photo-sure')"
                  >
                    Remove
                  </button>
                </div>
              }
            }
            @if (shelf.problem(); as trouble) {
              @if (trouble.id === p.id) {
                <p class="err" role="alert">{{ trouble.text }}</p>
              }
            }
          </li>
        }
      </ol>
    } @else {
      <p class="m">No photos yet. A product needs at least one before it can go on sale.</p>
    }

    @if (mayChange()) {
      <form class="form panel" novalidate (submit)="upload($event)">
        <h3 class="h">Add a photo</h3>
        <div class="field">
          <label class="l" for="photo-file">Photo</label>
          <input
            id="photo-file"
            class="field-in file"
            type="file"
            name="file"
            accept="image/jpeg,image/png,image/webp"
            [attr.aria-invalid]="adding.at('file') ? true : null"
            [attr.aria-describedby]="adding.at('file') ? 'photo-file-error' : null"
          />
          @if (adding.at('file'); as said) {
            <p class="err" id="photo-file-error">{{ said }}</p>
          }
        </div>
        <admin-choice
          label="Colour"
          name="colour"
          hint="Choose a colour when the photo shows only that one."
          [options]="colours()"
          [error]="adding.at('colour')"
        />
        <admin-field
          label="What the photo shows"
          name="alt"
          hint="For people who cannot see it, such as: The umbrella open, seen from above. Empty: the name of the product."
          [maxlength]="200"
          [error]="adding.at('alt')"
        />
        @if (adding.busy()) {
          <div class="sending" role="status">
            <progress max="100" [value]="sent()"></progress>
            <span>{{ sent() < 100 ? 'Sending the photo: ' + sent() + '%' : 'Preparing the photo.' }}</span>
          </div>
        }
        @if (adding.general(); as said) {
          <p class="err" role="alert">{{ said }}</p>
        }
        <div><button class="btn p" [disabled]="adding.busy()">Add the photo</button></div>
      </form>
    }
  `,
  styles: `
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 220px), 1fr));
      gap: 8px;
      padding: 0;
      list-style: none;
    }
    .grid > li {
      display: grid;
      align-content: start;
      gap: 8px;
    }
    .what {
      display: grid;
      gap: 2px;
      overflow-wrap: anywhere;
    }
    .file {
      height: auto;
      min-height: var(--tap);
      padding: 10px 12px;
    }
    .sending {
      display: grid;
      gap: 4px;
    }
    progress {
      width: 100%;
      accent-color: var(--acc);
    }
  `,
})
export class ProductPhotos {
  readonly product = input.required<ProductForm>();
  readonly mayChange = input(true);
  readonly saved = output<ProductForm>();

  private readonly server = inject(Server);
  private readonly panel = inject(PANEL);
  private readonly uploads = inject(Uploads);
  private readonly messages = inject(Messages);

  protected readonly shelf = new Shelf();
  protected readonly changing = new FormState();
  protected readonly adding = new FormState();
  /** How much of the photo has gone, from 0 to 100. */
  protected readonly sent = signal(0);

  protected readonly photos = computed(() => this.product().photos);
  private readonly path = computed(() => `${this.panel.api}/products/${this.product().id}/photos`);
  /** The colours of the sizes as saved: a photo may show one of them, or all. */
  protected readonly colours = computed<Option[]>(() => {
    const seen = new Map<string, string>();
    for (const v of this.product().variants) {
      if (v.colour && !seen.has(v.colour.toLowerCase())) seen.set(v.colour.toLowerCase(), v.colour);
    }
    return [{ value: '', label: 'All colours' }, ...[...seen.values()].map((c) => ({ value: c, label: c }))];
  });

  protected open(p: PhotoRow): void {
    this.changing.clear();
    this.shelf.open(p.id, 'changing');
  }

  protected async change(event: Event, p: PhotoRow): Promise<void> {
    let answer: ProductForm | undefined;
    const done = await this.changing.send(event, async (v) => {
      const text: PhotoText = { alt: v.text('alt'), colour: v.text('colour') };
      answer = await this.server.send<ProductForm>('PUT', `${this.path()}/${p.id}`, text);
    });
    if (done && answer) {
      this.saved.emit(answer);
      this.shelf.close(`ph-change-${p.id}`);
      this.messages.say('The photo is changed.');
    }
  }

  protected async move(p: PhotoRow, by: -1 | 1): Promise<void> {
    const ids = reordered(
      this.photos().map((x) => x.id),
      p.id,
      by,
    );
    const [there, other] = by < 0 ? ['up', 'down'] : ['down', 'up'];
    await this.shelf.run(
      p.id,
      async () => this.saved.emit(await this.server.send<ProductForm>('PUT', this.path(), { ids })),
      `ph-${there}-${p.id}`,
      `ph-${other}-${p.id}`,
    );
  }

  protected async remove(p: PhotoRow): Promise<void> {
    const all = this.photos();
    const i = all.findIndex((x) => x.id === p.id);
    const next = all[i + 1] ?? all[i - 1];
    const done = await this.shelf.run(
      p.id,
      async () => this.saved.emit(await this.server.send<ProductForm>('DELETE', `${this.path()}/${p.id}`)),
      ...(next ? [`ph-remove-${next.id}`] : []),
      'photo-file',
    );
    if (done) this.messages.say('The photo is removed.');
  }

  protected async upload(event: Event): Promise<void> {
    const form = event.target as HTMLFormElement;
    let answer: ProductForm | undefined;
    const done = await this.adding.send(event, async () => {
      const data = new FormData(form);
      const file = chosen(data);
      if (!file) throw mistake('file', 'Please choose a photo.');
      if (file.size > LARGEST) throw mistake('file', 'This photo is too large: at most 30 MB.');
      this.sent.set(0);
      answer = await this.uploads.send<ProductForm>(this.path(), data, (share) =>
        this.sent.set(Math.round(share * 100)),
      );
    });
    if (done && answer) {
      form.reset();
      this.saved.emit(answer);
      this.messages.say('The photo is added.');
    }
  }
}
