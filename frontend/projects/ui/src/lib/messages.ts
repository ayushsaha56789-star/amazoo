import { Component, inject, Service, signal } from '@angular/core';

import { Words } from './words';

export interface Message {
  text: string;
  /** What the button says and does, for example "Undo". */
  action?: { label: string; run: () => void };
}

const SHORT = 4000;
const WITH_BUTTON = 6000;

/**
 * One message at a time, at the bottom. A new one takes the place of the old one. It is said in the language the shop
 * speaks, also when the shop's server wrote it.
 */
@Service()
export class Messages {
  private readonly words = inject(Words);
  readonly now = signal<Message | null>(null);
  readonly shown = signal(false);
  private timer?: ReturnType<typeof setTimeout>;

  say(text: string, action?: Message['action']): void {
    clearTimeout(this.timer);
    this.now.set({
      text: this.words.tx(text),
      action: action && { ...action, label: this.words.tx(action.label) },
    });
    this.shown.set(true);
    this.timer = setTimeout(() => this.hide(), action ? WITH_BUTTON : SHORT);
  }

  hide(): void {
    clearTimeout(this.timer);
    this.shown.set(false);
  }
}

@Component({
  selector: 'ui-message-bar',
  template: `
    <div class="bar" role="status" [class.on]="messages.shown()">
      @if (messages.now(); as m) {
        <span>{{ m.text }}</span>
        @if (m.action; as a) {
          <button type="button" (click)="a.run(); messages.hide()">{{ a.label }}</button>
        }
      }
    </div>
  `,
  host: { '(document:keydown.escape)': 'messages.hide()' },
  styles: `
    .bar {
      position: fixed;
      z-index: 40;
      left: 50%;
      bottom: calc(var(--tabs) + 24px + env(safe-area-inset-bottom, 0px));
      transform: translate(-50%, 24px);
      opacity: 0;
      visibility: hidden;
      background: var(--acc);
      color: var(--on);
      border-radius: var(--radius);
      padding: 6px 16px;
      min-height: 56px;
      display: flex;
      gap: 12px;
      align-items: center;
      width: max-content;
      max-width: calc(100% - 32px);
      transition:
        transform var(--t-message) var(--ease),
        opacity var(--t-message) ease-out,
        visibility 0s var(--t-message);
    }
    .bar.on {
      opacity: 1;
      visibility: visible;
      transform: translate(-50%, 0);
      transition:
        transform var(--t-message) var(--ease),
        opacity var(--t-message) ease-out;
    }
    button {
      min-height: 44px;
      padding: 0 12px;
      margin-right: -10px;
      font-weight: 700;
      text-decoration: underline;
      text-underline-offset: 3px;
      border-radius: 4px;
    }
    button:focus-visible {
      outline-color: var(--on);
      outline-offset: -4px;
    }
  `,
})
export class MessageBar {
  protected readonly messages = inject(Messages);
}
