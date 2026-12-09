import { fill, isZero, rupees } from 'ui';
import { w } from '../words/t';

/** What delivery costs, in a sentence: "₹49 for an order, and nothing when its items come to ₹499 or more." Shown with | tx. */
export function deliveryCost(charge: string, free: string): string {
  return isZero(charge)
    ? w('Nothing: delivery is free.')
    : fill(w('{charge} for an order, and nothing when its items come to {free} or more.'), {
        charge: rupees(charge),
        free: rupees(free),
      });
}

/** The same as a sentence of its own: "Delivery costs ₹49 for an order, and nothing …", or "Delivery is free." Shown with | tx. */
export function deliveryLine(charge: string, free: string): string {
  return isZero(charge)
    ? w('Delivery is free.')
    : fill(
        w(
          'Delivery costs {charge} for an order, and nothing when its items come to {free} or more.',
        ),
        { charge: rupees(charge), free: rupees(free) },
      );
}

/** A phone number as a link that calls it: digits only, and the + of a country code. */
export function call(phone: string): string {
  return `tel:${phone.replace(/[^\d+]/g, '')}`;
}
