import { isZero, rupees } from 'ui';

/** What delivery costs, in a sentence: "₹49 for an order, and nothing when its items come to ₹499 or more." */
export function deliveryCost(charge: string, free: string): string {
  return isZero(charge)
    ? 'Nothing: delivery is free.'
    : `${rupees(charge)} for an order, and nothing when its items come to ${rupees(free)} or more.`;
}

/** The same as a sentence of its own: "Delivery costs ₹49 for an order, and nothing …", or "Delivery is free." */
export function deliveryLine(charge: string, free: string): string {
  return isZero(charge) ? 'Delivery is free.' : `Delivery costs ${deliveryCost(charge, free)}`;
}

/** A phone number as a link that calls it: digits only, and the + of a country code. */
export function call(phone: string): string {
  return `tel:${phone.replace(/[^\d+]/g, '')}`;
}
