import { afterNextRender, Service, signal } from '@angular/core';

/** What browsers offer for speaking. Some still call it by its old name. */
interface Recognition {
  lang: string;
  interimResults: boolean;
  onresult: (e: { results: ArrayLike<{ 0: { transcript: string } }> }) => void;
  onerror: (e: { error: string }) => void;
  onend: () => void;
  start(): void;
  stop(): void;
  abort(): void;
}
type Recognizer = new () => Recognition;

/** Spoken words, where the browser can do it. The sound never comes to the shop, only the words. */
@Service()
export class Speech {
  readonly possible = signal(false);
  readonly listening = signal(false);

  private recognizer?: Recognizer;
  private now?: Recognition;

  constructor() {
    afterNextRender(() => {
      const browser = window as { SpeechRecognition?: Recognizer; webkitSpeechRecognition?: Recognizer };
      this.recognizer = browser.SpeechRecognition ?? browser.webkitSpeechRecognition;
      this.possible.set(!!this.recognizer);
    });
  }

  /** Calls "heard" while somebody speaks, and "ended" once, with the reason if it did not work. */
  listen(heard: (words: string) => void, ended: (trouble: string) => void): void {
    if (!this.recognizer || this.now) return;
    const now = new this.recognizer();
    let trouble = '';
    now.lang = 'en-IN';
    now.interimResults = true;
    now.onresult = ({ results }) => heard(Array.from(results, (r) => r[0].transcript).join(' '));
    now.onerror = ({ error }) => (trouble = error);
    now.onend = () => {
      this.now = undefined;
      this.listening.set(false);
      ended(trouble);
    };
    this.now = now;
    this.listening.set(true);
    try {
      now.start();
    } catch {
      trouble = 'service-not-allowed';
      now.onend();
    }
  }

  /** Enough was said. */
  stop(): void {
    this.now?.stop();
  }

  /** Stops, and nobody is told. */
  forget(): void {
    if (!this.now) return;
    this.now.onresult = () => undefined;
    this.now.onend = () => undefined;
    this.now.abort();
    this.now = undefined;
    this.listening.set(false);
  }
}
