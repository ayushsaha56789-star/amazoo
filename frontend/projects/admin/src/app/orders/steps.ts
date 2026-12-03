/** The steps of a confirmed order, as the pages say them. */
export const STEP_NAMES: Readonly<Record<string, string>> = {
  CONFIRMED: 'To pack',
  PACKED: 'Packed',
  SHIPPED: 'With the courier',
  OUT: 'Out for delivery',
  DELIVERED: 'Delivered',
  CANCELLED: 'Cancelled',
};

/** The steps in the order they come, for the tabs of the list. */
export const STEPS = ['CONFIRMED', 'PACKED', 'SHIPPED', 'OUT', 'DELIVERED', 'CANCELLED'] as const;
