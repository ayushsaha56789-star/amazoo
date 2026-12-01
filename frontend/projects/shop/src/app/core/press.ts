/** Whether a tap on a link is ours. With a key held down, the browser opens the link the way it always does. */
export function takes(event: MouseEvent): boolean {
  if (event.button || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return false;
  event.preventDefault();
  return true;
}
