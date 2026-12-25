import { Component } from '@angular/core';

/**
 * Three soft lights, lime, violet and pink, that drift slowly behind every page. Only decoration: hidden from screen
 * readers, never in the way of a finger, and still for everybody whose device asks for less movement.
 * It comes after the first page (see app.html), so the shop is not a byte slower to open.
 * The tests wait for a still page; they leave out what repeats forever, as this does (see stillness in e2e/test.ts).
 */
@Component({
  selector: 'shop-ambient',
  host: { class: 'ambient', 'aria-hidden': 'true' },
  template: `<i></i><i></i><i></i>`,
  styles: `
    :host {
      position: fixed;
      inset: 0;
      z-index: -1;
      overflow: hidden;
      pointer-events: none;
      animation: appear 1.2s ease-out both;
      /* the shop's lime, violet and pink, pale enough that every word stays as easy to read as on the plain page
         (4.5 : 1 and more) */
      --b1: light-dark(rgb(200 245 38 / 0.22), rgb(200 245 38 / 0.08));
      --b2: light-dark(rgb(91 46 255 / 0.1), rgb(91 46 255 / 0.22));
      --b3: light-dark(rgb(255 77 157 / 0.12), rgb(255 77 157 / 0.12));
    }
    i {
      position: absolute;
      width: 64vmax;
      height: 64vmax;
      border-radius: 50%;
      background: radial-gradient(closest-side, var(--c), transparent);
      animation: drift 28s ease-in-out infinite alternate;
    }
    /* its brightest part stays up behind the bar at the top, where the page's own peach light already is */
    i:nth-child(1) {
      --c: var(--b1);
      left: -30vmax;
      top: -34vmax;
    }
    i:nth-child(2) {
      --c: var(--b2);
      right: -28vmax;
      top: 4vmax;
      animation-duration: 34s;
      animation-delay: -9s;
    }
    i:nth-child(3) {
      --c: var(--b3);
      left: 10vmax;
      bottom: -38vmax;
      animation-duration: 40s;
      animation-delay: -17s;
    }
    @keyframes drift {
      to {
        transform: translate(9vmax, 7vmax) scale(1.18);
      }
    }
    @media (prefers-reduced-motion: reduce) {
      :host,
      i {
        animation: none;
      }
    }
  `,
})
export class Ambient {}
