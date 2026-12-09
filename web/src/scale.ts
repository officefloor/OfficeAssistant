// Tells OfficeAssistant the scale this page shows at, as the person's desktop
// scales it, so each window it opens on the display is scaled the same. The
// display can not say, as xpra works in the screen's own pixels. Told again
// whenever it changes, such as moving to another screen or zooming the page.

export async function sendScale(scale: number): Promise<void> {
  await fetch('/api/display', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ scale })
  });
}

export function followScale(view: Window = window, send: (scale: number) => Promise<void> = sendScale): () => void {
  let stopped = false;
  let query: MediaQueryList | null = null;
  const changed = () => {
    if (stopped) {
      return;
    }
    const scale = view.devicePixelRatio || 1;
    void send(scale).catch(() => {
      // Not answering yet, so told on the next change
    });
    // Each query matches one scale, so a new one follows the next change
    query?.removeEventListener('change', changed);
    query = view.matchMedia ? view.matchMedia(`(resolution: ${scale}dppx)`) : null;
    query?.addEventListener('change', changed);
  };
  changed();
  return () => {
    stopped = true;
    query?.removeEventListener('change', changed);
  };
}
