/** The steps of a return, as the pages say them. */
export const RETURN_NAMES: Readonly<Record<string, string>> = {
  ASKED: 'To collect',
  COLLECTING: 'Being collected',
  RECEIVED: 'To refund',
  REFUNDED: 'Refunded',
  REFUSED: 'Refused',
  WITHDRAWN: 'Stopped',
};

/** The steps in the order they come, for the tabs of the list. */
export const RETURN_STEPS = ['ASKED', 'COLLECTING', 'RECEIVED', 'REFUNDED', 'REFUSED', 'WITHDRAWN'] as const;

/** Why the shopper sends things back, as they chose it. */
export const REASONS: Readonly<Record<string, string>> = {
  DAMAGED: 'It came broken or damaged',
  WRONG: 'It is not what they ordered',
  DIFFERENT: 'It looks different from the photos',
  FIT: 'It does not fit',
  MIND: 'They changed their mind',
  OTHER: 'Something else',
};
