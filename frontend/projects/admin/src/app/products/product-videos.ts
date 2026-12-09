import { Component, computed, inject, input, output, signal } from '@angular/core';
import type { ProductForm, VideoRow, VideoText } from 'ui';
import { Messages, Photo } from 'ui';

import { Uploads } from '../catalogue/uploads';
import { mistake } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { PANEL } from '../core/panel';
import { Server } from '../core/server';
import { chosen, reordered, seconds, Shelf } from './shelf';

const LARGEST = 120 * 1024 * 1024;

/**
 * The short videos of a product, filmed upright, 10 to 30 seconds long. The server makes them small enough for phones,
 * which takes a while, and only when the program ffmpeg is on its computer.
 */
@Component({
  selector: 'admin-product-videos',
  imports: [Photo, Field],
  template: `
    <p class="hint">
      Short videos filmed upright: 10 to 30 seconds, MP4, MOV or WebM, at most 120 MB. Shoppers see them on the product and
      in the video feed of the shop.
    </p>
    @if (videos().length) {
      <ol class="grid" aria-label="Videos, in their order">
        @for (v of videos(); track v.id; let i = $index, first = $first, last = $last) {
          <li class="panel">
            <div class="poster">
              <ui-photo [picture]="v.poster" sizes="(min-width: 760px) 160px, 40vw" [quiet]="true" />
              <span class="length">{{ length(v) }}</span>
            </div>
            @if (shelf.changing() === v.id) {
              <form class="form" novalidate (submit)="change($event, v)">
                <admin-field
                  label="What the video shows"
                  name="caption"
                  [value]="v.caption"
                  [maxlength]="200"
                  [first]="true"
                  [error]="changing.at('caption')"
                />
                @if (changing.general(); as said) {
                  <p class="err" role="alert">{{ said }}</p>
                }
                <div class="row">
                  <button class="btn p s" [disabled]="changing.busy()">Save</button>
                  <button class="btn s" type="button" (click)="shelf.close('vi-change-' + v.id)">Cancel</button>
                </div>
              </form>
            } @else if (shelf.removing() === v.id) {
              <p>Remove video {{ i + 1 }}?</p>
              <div class="row">
                <button class="btn p s" type="button" id="video-sure" [disabled]="shelf.busy()" (click)="remove(v)">
                  Yes, remove it
                </button>
                <button class="btn s" type="button" (click)="shelf.close('vi-remove-' + v.id)">Keep it</button>
              </div>
            } @else {
              <p class="what">{{ v.caption }}</p>
              @if (mayChange()) {
                <div class="row">
                  <button
                    class="btn s"
                    type="button"
                    [id]="'vi-up-' + v.id"
                    [disabled]="first || shelf.busy()"
                    [attr.aria-label]="'Move video ' + (i + 1) + ' earlier'"
                    (click)="move(v, -1)"
                  >
                    Earlier
                  </button>
                  <button
                    class="btn s"
                    type="button"
                    [id]="'vi-down-' + v.id"
                    [disabled]="last || shelf.busy()"
                    [attr.aria-label]="'Move video ' + (i + 1) + ' later'"
                    (click)="move(v, 1)"
                  >
                    Later
                  </button>
                  <button
                    class="btn s"
                    type="button"
                    [id]="'vi-change-' + v.id"
                    [attr.aria-label]="'Change video ' + (i + 1)"
                    (click)="open(v)"
                  >
                    Change
                  </button>
                  <button
                    class="btn s"
                    type="button"
                    [id]="'vi-remove-' + v.id"
                    [attr.aria-label]="'Remove video ' + (i + 1)"
                    (click)="shelf.open(v.id, 'removing'); shelf.focus('video-sure')"
                  >
                    Remove
                  </button>
                </div>
              }
            }
            @if (shelf.problem(); as trouble) {
              @if (trouble.id === v.id) {
                <p class="err" role="alert">{{ trouble.text }}</p>
              }
            }
          </li>
        }
      </ol>
    } @else {
      <p class="m">No videos yet. They are not needed, but they help shoppers decide.</p>
    }

    @if (mayChange()) {
      @if (product().canFilm) {
        <form class="form panel" novalidate (submit)="upload($event)">
          <h3 class="h">Add a video</h3>
          <div class="field">
            <label class="l" for="video-file">Video</label>
            <input
              id="video-file"
              class="field-in file"
              type="file"
              name="file"
              accept="video/mp4,video/quicktime,video/webm"
              [attr.aria-invalid]="adding.at('file') ? true : null"
              [attr.aria-describedby]="adding.at('file') ? 'video-file-error' : null"
            />
            @if (adding.at('file'); as said) {
              <p class="err" id="video-file-error">{{ said }}</p>
            }
          </div>
          <admin-field
            label="What the video shows"
            name="caption"
            hint="For people who cannot see it, such as: Opening the umbrella with one hand. Empty: the name of the product."
            [maxlength]="200"
            [error]="adding.at('caption')"
          />
          @if (adding.busy()) {
            <div class="sending" role="status">
              <progress max="100" [value]="sent() < 100 ? sent() : null"></progress>
              <span>
                {{ sent() < 100 ? 'Sending the video: ' + sent() + '%' : 'Preparing the video for phones. This can take a minute.' }}
              </span>
            </div>
          }
          @if (adding.general(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
          <div><button class="btn p" [disabled]="adding.busy()">Add the video</button></div>
        </form>
      } @else {
        <p class="m panel">
          This computer cannot take videos yet: the server needs the free program ffmpeg. The videos above stay in the shop.
        </p>
      }
    }
  `,
  styles: `
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 200px), 1fr));
      gap: 8px;
      padding: 0;
      list-style: none;
    }
    .grid > li {
      display: grid;
      align-content: start;
      gap: 8px;
    }
    .poster {
      position: relative;
      width: min(100%, 160px);
    }
    .poster ui-photo {
      aspect-ratio: 9 / 16;
    }
    .length {
      position: absolute;
      right: 6px;
      bottom: 6px;
      padding: 0 6px;
      border-radius: var(--radius);
      background: var(--acc);
      color: var(--on);
      font-size: 13px;
      line-height: 22px;
    }
    .what {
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
export class ProductVideos {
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
  /** How much of the video has gone, from 0 to 100. */
  protected readonly sent = signal(0);

  protected readonly videos = computed(() => this.product().videos);
  private readonly path = computed(() => `${this.panel.api}/products/${this.product().id}/videos`);

  protected length(v: VideoRow): string {
    return seconds(v.seconds);
  }

  protected open(v: VideoRow): void {
    this.changing.clear();
    this.shelf.open(v.id, 'changing');
  }

  protected async change(event: Event, v: VideoRow): Promise<void> {
    let answer: ProductForm | undefined;
    const done = await this.changing.send(event, async (values) => {
      const text: VideoText = { caption: values.text('caption') };
      answer = await this.server.send<ProductForm>('PUT', `${this.path()}/${v.id}`, text);
    });
    if (done && answer) {
      this.saved.emit(answer);
      this.shelf.close(`vi-change-${v.id}`);
      this.messages.say('The video is changed.');
    }
  }

  protected async move(v: VideoRow, by: -1 | 1): Promise<void> {
    const ids = reordered(
      this.videos().map((x) => x.id),
      v.id,
      by,
    );
    const [there, other] = by < 0 ? ['up', 'down'] : ['down', 'up'];
    await this.shelf.run(
      v.id,
      async () => this.saved.emit(await this.server.send<ProductForm>('PUT', this.path(), { ids })),
      `vi-${there}-${v.id}`,
      `vi-${other}-${v.id}`,
    );
  }

  protected async remove(v: VideoRow): Promise<void> {
    const all = this.videos();
    const i = all.findIndex((x) => x.id === v.id);
    const next = all[i + 1] ?? all[i - 1];
    const done = await this.shelf.run(
      v.id,
      async () => this.saved.emit(await this.server.send<ProductForm>('DELETE', `${this.path()}/${v.id}`)),
      ...(next ? [`vi-remove-${next.id}`] : []),
      'video-file',
    );
    if (done) this.messages.say('The video is removed.');
  }

  protected async upload(event: Event): Promise<void> {
    const form = event.target as HTMLFormElement;
    let answer: ProductForm | undefined;
    const done = await this.adding.send(event, async () => {
      const data = new FormData(form);
      const file = chosen(data);
      if (!file) throw mistake('file', 'Please choose a video.');
      if (file.size > LARGEST) throw mistake('file', 'This video is too large: at most 120 MB.');
      this.sent.set(0);
      answer = await this.uploads.send<ProductForm>(this.path(), data, (share) =>
        this.sent.set(Math.round(share * 100)),
      );
    });
    if (done && answer) {
      form.reset();
      this.saved.emit(answer);
      this.messages.say('The video is added.');
    }
  }
}
