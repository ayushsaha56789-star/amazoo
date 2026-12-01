/** True when the person asked their device for less movement. */
export function calm(): boolean {
  return matchMedia('(prefers-reduced-motion: reduce)').matches;
}

/** A value from motion.css, so no duration or curve is written down twice. */
function fromStyles(name: string): string {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim();
}

/** For Element.animate(): the duration and the curve of motion.css. */
export function timing(name: `--t-${string}`): KeyframeAnimationOptions {
  const text = fromStyles(name);
  const time = text.endsWith('ms') ? parseFloat(text) : parseFloat(text) * 1000;
  return { duration: calm() ? 0 : time || 0, easing: fromStyles('--ease') || 'ease-out' };
}
