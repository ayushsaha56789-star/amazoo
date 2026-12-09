import { Component, computed, inject, input, output } from '@angular/core';
import type { DepartmentRow, LabelText, ProductForm, ProductText, TagText, TaxText } from 'ui';

import { Area, Choice } from '../catalogue/fields';
import { mistake, moved } from '../catalogue/words';
import { Field, FormState, type Values } from '../core/forms';
import { PANEL } from '../core/panel';
import { Server } from '../core/server';

/** The tags of a product, by what they say. The search finds the product by them. */
const TAG_KINDS = [
  { kind: 'use', label: 'What it is for', hint: 'Such as: rain, travel' },
  { kind: 'person', label: 'Who it is for', hint: 'Such as: women, children' },
  { kind: 'material', label: 'What it is made of', hint: 'Such as: cotton, steel' },
  { kind: 'occasion', label: 'Occasions', hint: 'Such as: wedding, Diwali' },
  { kind: 'word', label: 'Other words for it', hint: 'Words shoppers may type that are not in the name, such as: brolly' },
] as const;

const ROLES = [
  { value: 'maker', label: 'The maker' },
  { value: 'packer', label: 'The packer' },
  { value: 'importer', label: 'The importer' },
];

const DAYS = 'Please write a whole number of days, such as 2.';

/** The GST rates of today, in percent (GST 2.0, from 22 September 2025). The server takes no other. */
const GST_RATES = ['0', '0.25', '1.5', '3', '5', '18', '40'];

const HSN = 'An HSN code has 4, 6 or 8 digits.';

/** The words of a product: its name, description, facts, tags, delivery and returns, and what its label must say. */
@Component({
  selector: 'admin-product-details',
  imports: [Field, Area, Choice],
  template: `
    <form class="form" novalidate (submit)="save($event)">
      <fieldset class="form" [disabled]="!mayChange()">
        <admin-choice
          label="Department"
          name="department"
          [options]="departmentChoices()"
          [value]="'' + (text().department ?? '')"
          [error]="form.at('department')"
        />
        <admin-field
          label="Name"
          name="name"
          hint="As shoppers say it, such as: Folding umbrella, navy blue"
          [value]="text().name"
          [maxlength]="120"
          [first]="isNew()"
          [error]="form.at('name')"
        />
        <admin-area
          label="Description"
          name="summary"
          hint="A few sentences: what it is, what it is good for, and how it feels."
          [rows]="6"
          [value]="text().summary"
          [maxlength]="3000"
          [error]="form.at('summary')"
        />
        <admin-area
          label="Short facts, one on each line"
          name="facts"
          hint="At most 15, such as: Opens with one push"
          [rows]="5"
          [value]="text().facts.join('\\n')"
          [error]="form.at('facts')"
        />
        <div class="two">
          <admin-field
            label="Sent within, days"
            name="dispatchDays"
            inputmode="numeric"
            hint="1 to 30 days after the order"
            [value]="'' + (text().dispatchDays ?? '')"
            [maxlength]="2"
            [error]="form.at('dispatchDays')"
          />
          <admin-field
            label="Returns open for, days"
            name="returnDays"
            inputmode="numeric"
            hint="0 to 60 days; 0 means no returns"
            [value]="'' + (text().returnDays ?? '')"
            [maxlength]="2"
            [error]="form.at('returnDays')"
          />
        </div>

        <fieldset class="form">
          <legend>Tags for the search</legend>
          <p class="hint">Words with commas between them. The search finds the product by them, and so do its filters.</p>
          @for (t of tagKinds; track t.kind) {
            <admin-field
              [label]="t.label"
              [name]="'tags.' + t.kind"
              [hint]="t.hint"
              [value]="tagsOf(t.kind)"
              [maxlength]="400"
              [error]="form.at('tags.' + t.kind)"
            />
          }
        </fieldset>

        <fieldset class="form">
          <legend>What the label says</legend>
          <p class="hint">The law asks the shop to show these, as they stand on the pack.</p>
          <div class="two">
            <admin-field
              label="Country of origin"
              name="label.countryOfOrigin"
              hint="Such as: India"
              [value]="label().countryOfOrigin"
              [maxlength]="60"
              [error]="form.at('label.countryOfOrigin')"
            />
            <admin-field
              label="Common name"
              name="label.commonName"
              hint="What it is, such as: Umbrella"
              [value]="label().commonName"
              [maxlength]="120"
              [error]="form.at('label.commonName')"
            />
          </div>
          <admin-field
            label="Net quantity"
            name="label.netQuantity"
            hint="Such as: 1 piece, 500 g, 2 litres"
            [value]="label().netQuantity"
            [maxlength]="60"
            [error]="form.at('label.netQuantity')"
          />
          <div class="two">
            <admin-field
              label="Units in one pack"
              name="label.unitAmount"
              hint="For the price of one unit, such as 3 for a pack of 3. Empty when it is one piece."
              [value]="'' + (label().unitAmount ?? '')"
              [maxlength]="10"
              [error]="form.at('label.unitAmount')"
            />
            <admin-field
              label="One unit is"
              name="label.unitName"
              hint="Such as: umbrella, 100 g, litre"
              [value]="label().unitName"
              [maxlength]="20"
              [error]="form.at('label.unitName')"
            />
          </div>
          <admin-choice
            label="The label names"
            name="label.makerRole"
            [options]="roles"
            [value]="label().makerRole"
            [error]="form.at('label.makerRole')"
          />
          <admin-field
            label="Their name"
            name="label.makerName"
            [value]="label().makerName"
            [maxlength]="120"
            [error]="form.at('label.makerName')"
          />
          <admin-area
            label="Their address"
            name="label.makerAddress"
            [rows]="3"
            [value]="label().makerAddress"
            [maxlength]="300"
            [error]="form.at('label.makerAddress')"
          />
          <admin-field
            label="Customer care: name"
            name="label.careName"
            [value]="label().careName"
            [maxlength]="120"
            [error]="form.at('label.careName')"
          />
          <admin-area
            label="Customer care: address"
            name="label.careAddress"
            [rows]="3"
            [value]="label().careAddress"
            [maxlength]="300"
            [error]="form.at('label.careAddress')"
          />
          <div class="two">
            <admin-field
              label="Customer care: phone"
              name="label.carePhone"
              autocomplete="off"
              [value]="label().carePhone"
              [maxlength]="20"
              [plain]="true"
              [error]="form.at('label.carePhone')"
            />
            <admin-field
              label="Customer care: email"
              name="label.careEmail"
              type="email"
              [value]="label().careEmail"
              [maxlength]="120"
              [plain]="true"
              [error]="form.at('label.careEmail')"
            />
          </div>
        </fieldset>

        <fieldset class="form">
          <legend>Tax on the invoice</legend>
          <p class="hint">What the invoices of this product say. Your accountant gives you both.</p>
          <div class="two">
            <admin-choice
              label="GST rate"
              name="tax.gstRate"
              hint="The price shoppers see already has the GST in it."
              [options]="rateChoices()"
              [value]="'' + (tax().gstRate ?? '')"
              [error]="form.at('tax.gstRate')"
            />
            <admin-field
              label="HSN code"
              name="tax.hsn"
              inputmode="numeric"
              hint="4, 6 or 8 digits, such as 6601 for umbrellas. It may stay empty."
              [value]="tax().hsn"
              [maxlength]="11"
              [plain]="true"
              [error]="form.at('tax.hsn')"
            />
          </div>
        </fieldset>

        @if (form.general(); as said) {
          <p class="err" role="alert">{{ said }}</p>
        }
        @if (mayChange()) {
          <div>
            <button class="btn p" [disabled]="form.busy()">{{ isNew() ? 'Add the product' : 'Save the details' }}</button>
          </div>
        }
      </fieldset>
    </form>
  `,
  styles: `
    .two {
      display: grid;
      gap: 16px;
    }
    @media (min-width: 640px) {
      .two {
        grid-template-columns: 1fr 1fr;
      }
    }
  `,
})
export class ProductDetails {
  readonly text = input.required<ProductText>();
  readonly departments = input.required<readonly DepartmentRow[]>();
  /** Empty for a new product. */
  readonly product = input<number>();
  readonly mayChange = input(true);
  readonly saved = output<ProductForm>();

  private readonly server = inject(Server);
  private readonly panel = inject(PANEL);

  protected readonly form = new FormState();
  protected readonly tagKinds = TAG_KINDS;
  protected readonly roles = ROLES;
  protected readonly isNew = computed(() => !this.product());
  protected readonly label = computed<LabelText>(() => this.text().label);
  protected readonly tax = computed<TaxText>(() => this.text().tax);
  /** A rate that is not offered any more stays in the list, so that it is not lost unseen; the server asks for a new one. */
  protected readonly rateChoices = computed(() => {
    const now = this.tax().gstRate;
    const rates = now == null || GST_RATES.includes(String(now)) ? GST_RATES : [...GST_RATES, String(now)];
    return [
      { value: '', label: 'No rate yet' },
      ...rates.map((r) => ({ value: r, label: GST_RATES.includes(r) ? `${r}%` : `${r}% (not a rate any more)` })),
    ];
  });
  /** "Choose a department" only while none is chosen, so that none is chosen by mistake. */
  protected readonly departmentChoices = computed(() => [
    ...(this.text().department ? [] : [{ value: '', label: 'Choose a department' }]),
    ...this.departments().map((d) => ({ value: String(d.id), label: d.name })),
  ]);

  protected tagsOf(kind: string): string {
    return this.text()
      .tags.filter((t) => t.kind === kind)
      .map((t) => t.value)
      .join(', ');
  }

  protected async save(event: Event): Promise<void> {
    let answer: ProductForm | undefined;
    const done = await this.form.send(event, async (v) => {
      const text = this.read(v);
      const id = this.product();
      try {
        answer = id
          ? await this.server.send<ProductForm>('PUT', `${this.panel.api}/products/${id}`, text)
          : await this.server.send<ProductForm>('POST', `${this.panel.api}/products`, text);
      } catch (e) {
        throw moved(e, (field) => this.place(field, text));
      }
    });
    if (done && answer) this.saved.emit(answer);
  }

  /** The form as the server takes it; mistakes it can see already are shown at once. */
  private read(v: Values): ProductText {
    const days = (name: string): number => {
      const typed = v.text(name);
      if (!/^\d{1,3}$/.test(typed)) throw mistake(name, DAYS);
      return Number(typed);
    };
    const units = v.text('label.unitAmount').replace(/[,\s]/g, '');
    if (units && !/^\d{1,7}(\.\d{1,3})?$/.test(units)) {
      throw mistake('label.unitAmount', 'Please write a number, such as 3, or leave it empty.');
    }
    const hsn = v.text('tax.hsn').replace(/\s+/g, '');
    if (!/^(\d{4}|\d{6}|\d{8})?$/.test(hsn)) throw mistake('tax.hsn', HSN);
    const rate = v.text('tax.gstRate');
    const tags: TagText[] = [];
    for (const { kind } of TAG_KINDS) {
      for (const value of v.text(`tags.${kind}`).split(',')) {
        const plain = value.trim().replace(/\s+/g, ' ');
        if (plain && !tags.some((t) => t.kind === kind && t.value.toLowerCase() === plain.toLowerCase())) {
          tags.push({ kind, value: plain });
        }
      }
    }
    const l = (name: keyof LabelText): string => v.text(`label.${name}`);
    return {
      version: this.text().version ?? 0,
      // nothing chosen is 0, and the server says "Please choose a department."
      department: Number(v.text('department')),
      name: v.text('name').replace(/\s+/g, ' '),
      summary: v.text('summary'),
      facts: v
        .text('facts')
        .split('\n')
        .map((f) => f.trim())
        .filter(Boolean),
      dispatchDays: days('dispatchDays'),
      returnDays: days('returnDays'),
      tags,
      label: {
        countryOfOrigin: l('countryOfOrigin'),
        commonName: l('commonName'),
        netQuantity: l('netQuantity'),
        makerRole: l('makerRole'),
        makerName: l('makerName'),
        makerAddress: l('makerAddress'),
        unitAmount: units ? Number(units) : undefined,
        unitName: l('unitName'),
        careName: l('careName'),
        careAddress: l('careAddress'),
        carePhone: l('carePhone'),
        careEmail: l('careEmail'),
      },
      tax: { hsn, gstRate: rate ? Number(rate) : undefined },
    };
  }

  /** Where a mistake in a list is shown: "facts[2]" at the facts, as "Line 3: …". */
  private place(field: string, text: ProductText): { field: string; prefix?: string } | null {
    const fact = /^facts\[(\d+)]/.exec(field);
    if (fact) return { field: 'facts', prefix: `Line ${Number(fact[1]) + 1}: ` };
    const tag = /^tags\[(\d+)]/.exec(field);
    if (tag) {
      const t = text.tags[Number(tag[1])];
      return t ? { field: `tags.${t.kind}`, prefix: `“${t.value}”: ` } : { field: 'tags.use' };
    }
    if (field === 'tags') return { field: 'tags.use' };
    return null;
  }
}
