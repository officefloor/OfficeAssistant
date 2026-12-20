import { describe, expect, it } from 'vitest';
import { againLabel } from './GoingLive';

describe('againLabel', () => {
  it('names the secret typed again, without its rule', () => {
    expect(againLabel('Password, at least 12 characters')).toBe('Password again');
    expect(againLabel('Password')).toBe('Password again');
  });
});
