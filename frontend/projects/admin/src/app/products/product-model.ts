import { Component, computed, inject, input, output, signal } from '@angular/core';
import type { ModelRow, ModelText, ProductForm } from 'ui';
import { Messages } from 'ui';

import { Uploads } from '../catalogue/uploads';
import { mistake } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { PANEL } from '../core/panel';
import { Server } from '../core/server';
import { chosen, Shelf } from './shelf';

/** As the server allows: 25 MB. */
const LARGEST = 25 * 1024 * 1024;
/** A product has one model at most, so the shelf holds just this one. */
const ONE = 1;

/** "Blue, Black and Green". */
function listed(names: readonly string[]): string {
  return names.length < 2 ? names.join('') : `${names.slice(0, -1).join(', ')} and ${names.at(-1)}`;
}

/**
 * The 3D model of a product: one .glb file, which shoppers turn on the product page and, on a phone, see in their room
 * at its real size. A model can hold a colour for each colour of the product, named as here: the shop then shows the
 * one that is chosen. The server checks the file before it keeps it.
 */
@Component({
  selector: 'admin-product-model',
  imports: [Field],
  template: `
    <p class="hint">
      One 3D model in the glTF binary format (.glb), at most 25 MB, with its pictures inside it. Shoppers turn it on the
      product page and, on a phone, see it in their room at its real size, so it must be made in metres. Colours in the
      model named as the colours here follow the colour a shopper chooses.
    </p>
    @if (model(); as m) {
      <div class="panel now">
        @if (shelf.changing()) {
          <form class="form" novalidate (submit)="change($event)">
            <admin-field
              label="What the model shows"
              name="alt"
              [value]="m.alt"
              [maxlength]="200"
              [first]="true"
              [error]="changing.at('alt')"
            />
            @if (changing.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div class="row">
              <button class="btn p s" [disabled]="changing.busy()">Save</button>
              <button class="btn s" type="button" (click)="shelf.close('model-change')">Cancel</button>
            </div>
          </form>
        } @else if (shelf.removing()) {
          <p>Remove the 3D model? Shoppers then see the photos only.</p>
          <div class="row">
            <button class="btn p s" type="button" id="model-sure" [disabled]="shelf.busy()" (click)="remove()">
              Yes, remove it
            </button>
            <button class="btn s" type="button" (click)="shelf.close('model-remove')">Keep it</button>
          </div>
        } @else {
          <p class="what">{{ m.alt }}</p>
          <p class="m">
            {{ megabytes(m) }} ·
            <a class="lk" [href]="'/media/' + m.media + '/model.glb'" download="model.glb">Download the file</a>
          </p>
          <p>{{ m.variants.length ? 'Its colours: ' + listed(m.variants) + '.' : 'It has one colour of its own.' }}</p>
          @if (m.variants.length && missing().length) {
            <p class="m">
              Not in the model: {{ listed(missing()) }}. Shoppers who choose {{ missing().length === 1 ? 'it' : 'them' }}
              see the model in its own colour, and are told so.
            </p>
          }
          @if (mayChange()) {
            <div class="row">
              <button class="btn s" type="button" id="model-change" (click)="open()">Change</button>
              <button
                class="btn s"
                type="button"
                id="model-remove"
                (click)="shelf.open(one, 'removing'); shelf.focus('model-sure')"
              >
                Remove
              </button>
            </div>
          }
        }
        @if (shelf.problem(); as trouble) {
          <p class="err" role="alert">{{ trouble.text }}</p>
        }
      </div>
    } @else {
      <p class="m">No 3D model yet. It is not needed: the photos show the product, and a model helps most with things
        people want to see from every side, such as a shoe or a lamp.</p>
    }

    @if (mayChange()) {
      <form class="form panel" novalidate (submit)="upload($event)">
        <h3 class="h">{{ model() ? 'Put another 3D model in its place' : 'Add a 3D model' }}</h3>
        <div class="field">
          <label class="l" for="model-file">3D model</label>
          <input
            id="model-file"
            class="field-in file"
            type="file"
            name="file"
            accept=".glb,model/gltf-binary"
            [attr.aria-invalid]="adding.at('file') ? true : null"
            [attr.aria-describedby]="adding.at('file') ? 'model-file-error' : null"
          />
          @if (adding.at('file'); as said) {
            <p class="err" id="model-file-error">{{ said }}</p>
          }
        </div>
        <admin-field
          label="What the model shows"
          name="alt"
          [hint]="'For people who cannot see it, such as: Steel water bottle with a loop on its cap. Empty: 3D model of ' + product().text.name + '.'"
          [maxlength]="200"
          [error]="adding.at('alt')"
        />
        @if (adding.busy()) {
          <div class="sending" role="status">
            <progress max="100" [value]="sent() < 100 ? sent() : null"></progress>
            <span>{{ sent() < 100 ? 'Sending the 3D model: ' + sent() + '%' : 'Checking the 3D model.' }}</span>
          </div>
        }
        @if (adding.general(); as said) {
          <p class="err" role="alert">{{ said }}</p>
        }
        <div>
          <button class="btn p" [disabled]="adding.busy()">{{ model() ? 'Put in this model' : 'Add the 3D model' }}</button>
        </div>
      </form>
    }
  `,
  styles: `
    .now {
      display: grid;
      gap: 8px;
    }
    .what {
      font-weight: 600;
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
export class ProductModel {
  readonly product = input.required<ProductForm>();
  readonly mayChange = input(true);
  readonly saved = output<ProductForm>();

  private readonly server = inject(Server);
  private readonly panel = inject(PANEL);
  private readonly uploads = inject(Uploads);
  private readonly messages = inject(Messages);

  protected readonly one = ONE;
  protected readonly listed = listed;
  protected readonly shelf = new Shelf();
  protected readonly changing = new FormState();
  protected readonly adding = new FormState();
  /** How much of the file has gone, from 0 to 100. */
  protected readonly sent = signal(0);

  protected readonly model = computed(() => this.product().model);
  /** The colours of the product that the model does not hold, in the order of its sizes and colours. */
  protected readonly missing = computed(() => {
    const has = new Set(this.model()?.variants ?? []);
    return [...new Set(this.product().variants.map((v) => v.colour))].filter((c) => c && !has.has(c));
  });
  private readonly path = computed(() => `${this.panel.api}/products/${this.product().id}/model`);

  /** "1.4 MB", as the shop tells shoppers before they fetch it. */
  protected megabytes(m: ModelRow): string {
    return `${(m.bytes / 1_000_000).toFixed(1)} MB`;
  }

  protected open(): void {
    this.changing.clear();
    this.shelf.open(ONE, 'changing');
  }

  protected async change(event: Event): Promise<void> {
    let answer: ProductForm | undefined;
    const done = await this.changing.send(event, async (values) => {
      const text: ModelText = { alt: values.text('alt') };
      answer = await this.server.send<ProductForm>('PUT', this.path(), text);
    });
    if (done && answer) {
      this.saved.emit(answer);
      this.shelf.close('model-change');
      this.messages.say('The 3D model is changed.');
    }
  }

  protected async remove(): Promise<void> {
    const done = await this.shelf.run(
      ONE,
      async () => this.saved.emit(await this.server.send<ProductForm>('DELETE', this.path())),
      'model-file',
    );
    if (done) this.messages.say('The 3D model is removed.');
  }

  protected async upload(event: Event): Promise<void> {
    const form = event.target as HTMLFormElement;
    const had = !!this.model();
    let answer: ProductForm | undefined;
    const done = await this.adding.send(event, async () => {
      const data = new FormData(form);
      const file = chosen(data);
      if (!file) throw mistake('file', 'Please choose a 3D model: a .glb file.');
      if (!/\.glb$/i.test(file.name)) throw mistake('file', 'Please choose a 3D model in the glTF binary format: a .glb file.');
      if (file.size > LARGEST) throw mistake('file', 'This 3D model is too large: at most 25 MB.');
      this.sent.set(0);
      answer = await this.uploads.send<ProductForm>(this.path(), data, (share) =>
        this.sent.set(Math.round(share * 100)),
      );
    });
    if (done && answer) {
      form.reset();
      this.shelf.problem.set(null);
      this.saved.emit(answer);
      this.messages.say(had ? 'The new 3D model is in place.' : 'The 3D model is added.');
    }
  }
}
