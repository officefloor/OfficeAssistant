import type { LocalMessage } from './api';

// How a message reaches a person, in plain words, so other kinds join the list
export function kindWords(kind: string): string {
  return kind === 'email' ? 'Email' : 'Message';
}

export function subjectWords(message: LocalMessage): string {
  return message.subject?.trim() || `${kindWords(message.kind)} with no subject`;
}

// When a message was sent: the time today, with the day otherwise
export function sentWords(sent: number, now: Date = new Date()): string {
  const at = new Date(sent);
  const time = at.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
  return at.toDateString() === now.toDateString()
    ? time
    : `${at.toLocaleDateString([], { day: 'numeric', month: 'short' })}, ${time}`;
}

// How many messages the person has not yet been shown
export function countNew(messages: LocalMessage[], seen: ReadonlySet<string>): number {
  return messages.filter((message) => !seen.has(message.id)).length;
}

// The message's own HTML, for a sandboxed frame. Its policy lets it show
// pictures and its own look, and nothing else, and its links open nowhere
export function frameContent(html: string): string {
  return (
    '<!doctype html><meta charset="utf-8">' +
    '<meta http-equiv="Content-Security-Policy" content="default-src \'none\'; img-src https: data:; ' +
    'style-src https: \'unsafe-inline\'; font-src https: data:">' +
    `<base target="_blank">${html}`
  );
}
