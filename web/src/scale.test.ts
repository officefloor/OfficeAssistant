import { describe, expect, it } from 'vitest';
import { followScale } from './scale';

class Query extends EventTarget {}

function view(scale: number) {
  const queries: { media: string; query: Query }[] = [];
  const window = {
    devicePixelRatio: scale,
    matchMedia: (media: string) => {
      const query = new Query();
      queries.push({ media, query });
      return query;
    }
  };
  return { window, queries };
}

describe('the scale the page shows at', () => {
  it('is told as the page opens, and again as it changes', async () => {
    const { window, queries } = view(2);
    const sent: number[] = [];
    const stop = followScale(window as unknown as Window, async (scale) => {
      sent.push(scale);
    });
    expect(sent).toEqual([2]);
    expect(queries[0].media).toBe('(resolution: 2dppx)');

    // Zoomed, or moved to another screen
    window.devicePixelRatio = 2.5;
    queries[0].query.dispatchEvent(new Event('change'));
    expect(sent).toEqual([2, 2.5]);
    expect(queries[1].media).toBe('(resolution: 2.5dppx)');

    stop();
    queries[1].query.dispatchEvent(new Event('change'));
    expect(sent).toEqual([2, 2.5]);
  });

  it('carries on when Office Assistant does not answer', () => {
    const { window } = view(1.5);
    expect(() => followScale(window as unknown as Window, () => Promise.reject(new Error('starting')))).not.toThrow();
  });
});
