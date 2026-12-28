import { describe, expect, it } from 'vitest';
import type { LocalMessage } from './api';
import { countNew, frameContent, kindWords, sentWords, subjectWords } from './messages';

const message = (id: string, more: Partial<LocalMessage> = {}): LocalMessage => ({
  id,
  kind: 'email',
  to: 'ada@example.com',
  sent: 0,
  ...more
});

describe('messages', () => {
  it('counts only those not yet shown', () => {
    expect(countNew([message('1'), message('2'), message('3')], new Set(['2']))).toBe(2);
    expect(countNew([], new Set(['2']))).toBe(0);
  });

  it('names each kind and a missing subject in plain words', () => {
    expect(kindWords('email')).toBe('Email');
    expect(kindWords('something-new')).toBe('Message');
    expect(subjectWords(message('1', { subject: 'Your receipt' }))).toBe('Your receipt');
    expect(subjectWords(message('1', { subject: ' ' }))).toBe('Email with no subject');
  });

  it('gives the day only when not sent today', () => {
    const now = new Date(2026, 11, 28, 15, 0);
    expect(sentWords(new Date(2026, 11, 28, 14, 5).getTime(), now)).not.toContain(',');
    expect(sentWords(new Date(2026, 11, 27, 14, 5).getTime(), now)).toContain('27');
  });

  it('lets nothing in a message run or open', () => {
    const content = frameContent('<p>Hello</p>');
    expect(content).toContain("default-src 'none'");
    expect(content).not.toContain('script-src');
    expect(content.indexOf('Content-Security-Policy')).toBeLessThan(content.indexOf('<p>Hello</p>'));
  });
});
