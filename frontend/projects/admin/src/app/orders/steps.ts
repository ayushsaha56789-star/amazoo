/** The steps of a confirmed order, as the pages say them. */
export const STEP_NAMES: Readonly<Record<string, string>> = {
  CONFIRMED: 'To pack',
  PACKED: 'Packed',
  SHIPPED: 'With the courier',
  OUT: 'Out for delivery',
  DELIVERED: 'Delivered',
  RETURNING: 'Coming back',
  BACK: 'Back in the shop',
  CANCELLED: 'Cancelled',
};

/** The steps in the order they come, for the tabs of the list. */
export const STEPS = ['CONFIRMED', 'PACKED', 'SHIPPED', 'OUT', 'DELIVERED', 'RETURNING', 'BACK', 'CANCELLED'] as const;

/** Why a parcel was not delivered, as the courier says it. */
export const UNDELIVERED: Readonly<Record<string, string>> = {
  REFUSED: 'Refused at the door',
  AWAY: 'Nobody there to take it',
  ADDRESS: 'The courier could not find the address',
  OTHER: 'Another reason',
};
