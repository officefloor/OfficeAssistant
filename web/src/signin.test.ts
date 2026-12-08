// @vitest-environment jsdom
//
// Tests the extension offering the application's seed users in its window, as
// a password manager does. It is in OfficeAssistant's jar, not the page, but
// is plain JavaScript, so it is tested here with the page's tools.
import { beforeEach, describe, expect, it } from 'vitest';
import SIGNIN from '../../src/main/resources/net/officefloor/assistant/signin/signin.js?raw';

interface SignIn {
  boxes: (input: EventTarget | null) => { username: HTMLInputElement; password: HTMLInputElement } | null;
  choices: () => HTMLButtonElement[];
  hide: () => void;
}

const USERS = [
  { username: 'alice', password: 'try-it-locally', groups: ['admin'] },
  { username: 'bob', password: 'also-local', groups: [] }
];

function start(address: string, users: unknown = USERS): SignIn | undefined {
  const scope = window as unknown as { officeAssistantSignIn?: SignIn };
  scope.officeAssistantSignIn = undefined;
  new Function('OFFICEASSISTANT_SIGNIN', SIGNIN)({ address, users });
  return scope.officeAssistantSignIn;
}

function signInPage() {
  document.body.innerHTML =
    '<form><input id="name" type="text"><input id="password" type="password"><button>Sign in</button></form>' +
    '<input id="search" type="search">';
  return {
    name: document.getElementById('name') as HTMLInputElement,
    password: document.getElementById('password') as HTMLInputElement,
    search: document.getElementById('search') as HTMLInputElement
  };
}

describe('signing in from a list', () => {
  beforeEach(() => {
    document.body.innerHTML = '';
  });

  it('finds the user name and password boxes from either', () => {
    const signIn = start(window.location.origin)!;
    const { name, password, search } = signInPage();
    expect(signIn.boxes(name)).toEqual({ username: name, password });
    expect(signIn.boxes(password)).toEqual({ username: name, password });
    expect(signIn.boxes(search)).toBeNull();
  });

  it('offers each seed user with its groups, then fills both boxes as typing would', () => {
    const signIn = start(window.location.origin)!;
    const { name, password } = signInPage();
    const typed: string[] = [];
    for (const box of [name, password]) {
      box.addEventListener('input', () => typed.push(`${box.id}=${box.value}`));
    }

    name.focus();
    const choices = signIn.choices();
    expect(choices.map((choice) => choice.textContent)).toEqual(['alice, admin', 'bob']);

    choices[0].click();
    expect(name.value).toBe('alice');
    expect(password.value).toBe('try-it-locally');
    expect(typed).toEqual(['name=alice', 'password=try-it-locally']);
    // Closed, so the person presses Sign in
    expect(signIn.choices()).toEqual([]);
  });

  it('keeps the list from the page and from what reads it', () => {
    const signIn = start(window.location.origin)!;
    const { password } = signInPage();
    password.focus();
    expect(signIn.choices()).toHaveLength(2);
    const host = document.body.lastElementChild as HTMLElement;
    expect(host.getAttribute('aria-hidden')).toBe('true');
    // A closed layer of its own, so the page sees none of the users
    expect(host.shadowRoot).toBeNull();
    expect(document.body.textContent).not.toContain('alice');
  });

  it('closes with Escape, and on leaving the box', () => {
    const signIn = start(window.location.origin)!;
    const { name, search } = signInPage();
    name.focus();
    expect(signIn.choices()).toHaveLength(2);
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(signIn.choices()).toEqual([]);

    // Clicked again, it is offered again
    name.click();
    expect(signIn.choices()).toHaveLength(2);
    search.focus();
    expect(signIn.choices()).toEqual([]);
  });

  it('offers nothing on another address, or without seed users', () => {
    expect(start('https://localhost:8443')).toBeUndefined();
    expect(start('not an address')).toBeUndefined();
    expect(start(window.location.origin, [])).toBeUndefined();
  });
});
