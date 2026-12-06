// Reads OfficeAssistant's answers aloud, with the voice of the person's own
// browser. Nothing is added to the image for this.

import { useEffect, useState } from 'react';

function hasVoices(): boolean {
  return canSpeak() && window.speechSynthesis.getVoices().length > 0;
}

// Whether this browser can read aloud: it must have the feature, and a voice
// to read with. Browsers find their voices a moment after the page opens, so
// this starts false and turns true once they are found.
export function useCanReadAloud(): boolean {
  const [able, setAble] = useState(hasVoices);
  useEffect(() => {
    if (!canSpeak()) {
      return;
    }
    const check = () => setAble(hasVoices());
    check();
    window.speechSynthesis.addEventListener?.('voiceschanged', check);
    // Some browsers find their voices without saying so
    const timers = [250, 1000, 3000].map((wait) => window.setTimeout(check, wait));
    return () => {
      window.speechSynthesis.removeEventListener?.('voiceschanged', check);
      timers.forEach((timer) => window.clearTimeout(timer));
    };
  }, []);
  return able;
}

export function canSpeak(): boolean {
  return (
    typeof window !== 'undefined' &&
    !!window.speechSynthesis &&
    typeof window.speechSynthesis.getVoices === 'function' &&
    typeof SpeechSynthesisUtterance !== 'undefined'
  );
}

// Where the browser remembers whether answers are read aloud
const READ_ALOUD = 'officeassistant.readAloud';

function wasReadingAloud(): boolean {
  try {
    return canSpeak() && window.localStorage.getItem(READ_ALOUD) === 'on';
  } catch {
    return false;
  }
}

// Whether answers are read aloud, chosen in the settings menu, and who wants to know
let readingAloud = wasReadingAloud();
const readAloudWatchers = new Set<(on: boolean) => void>();

export function isReadingAloud(): boolean {
  return readingAloud;
}

export function setReadingAloud(on: boolean): void {
  readingAloud = on;
  if (!on) {
    hush();
  }
  try {
    window.localStorage.setItem(READ_ALOUD, on ? 'on' : 'off');
  } catch {
    // Not remembered, which only means it starts off next time
  }
  readAloudWatchers.forEach((watcher) => watcher(on));
}

// Whether answers are read aloud, kept up to date as it is changed
export function useReadAloud(): boolean {
  const [on, setOn] = useState(readingAloud);
  useEffect(() => {
    readAloudWatchers.add(setOn);
    setOn(readingAloud);
    return () => {
      readAloudWatchers.delete(setOn);
    };
  }, []);
  return on;
}

// A voice on the person's own computer for their language, so the words stay
// there. Without one, the browser uses its usual voice.
function voice(language: string): SpeechSynthesisVoice | null {
  const spoken = language.split('-')[0].toLowerCase();
  const voices = window.speechSynthesis
    .getVoices()
    .filter((candidate) => candidate.localService && candidate.lang.toLowerCase().startsWith(spoken));
  return (
    voices.find((candidate) => candidate.lang.toLowerCase() === language.toLowerCase()) ??
    voices.find((candidate) => candidate.default) ??
    voices[0] ??
    null
  );
}

// Told how the reading of some words goes, so the page can follow it
export interface Follow {
  // Reading has reached this part of the words, from 0 to 1
  progress(part: number): void;
  // Reading has ended, and whether nothing else waits to be read
  end(last: boolean): void;
}

// Words a minute of a voice at its usual speed, to follow a voice that does
// not say where it is
const WORDS_A_MINUTE = 160;

// What waits to be said until the person first presses or clicks on the page,
// as browsers only let a page talk after that, and who wants to know, so the
// page can offer a button to start. It is said at the first press anywhere.
let held: { words: string; follow?: Follow }[] = [];
const holdWatchers = new Set<(holding: boolean) => void>();
const RELEASING = ['pointerdown', 'keydown'] as const;

// Whether something waits to be said until the person presses or clicks on the page
export function useHoldingSpeech(): boolean {
  const [holding, setHolding] = useState(held.length > 0);
  useEffect(() => {
    holdWatchers.add(setHolding);
    setHolding(held.length > 0);
    return () => {
      holdWatchers.delete(setHolding);
    };
  }, []);
  return holding;
}

// Whether the browser lets the page talk yet. A browser that can not say is
// tried, and holds the words if it refuses.
function allowed(): boolean {
  const activation = (navigator as Navigator & { userActivation?: { hasBeenActive: boolean } }).userActivation;
  return !activation || activation.hasBeenActive;
}

function hold(words: string, follow?: Follow): void {
  held.push({ words, follow });
  if (held.length === 1) {
    RELEASING.forEach((name) => window.addEventListener(name, release, true));
    holdWatchers.forEach((watcher) => watcher(true));
  }
}

// Says what was held, now the person has pressed or clicked on the page
function release(): void {
  const waiting = held;
  forget();
  waiting.forEach((item) => speak(item.words, item.follow));
}

function forget(): void {
  if (held.length > 0) {
    held = [];
    RELEASING.forEach((name) => window.removeEventListener(name, release, true));
    holdWatchers.forEach((watcher) => watcher(false));
  }
}

// Whether the browser is reading, or has words queued to read
export function isSpeaking(): boolean {
  return canSpeak() && (window.speechSynthesis.speaking || window.speechSynthesis.pending);
}

// Says the text, after anything already being said, telling the follow how it goes
export function say(text: string, follow?: Follow): void {
  if (!canSpeak()) {
    return;
  }
  // Marks that format the text are not words
  const words = text.replace(/[*_#`>|~]/g, '').replace(/\s+/g, ' ').trim();
  if (!words) {
    return;
  }
  if (allowed()) {
    speak(words, follow);
  } else {
    hold(words, follow);
  }
}

function speak(words: string, follow?: Follow): void {
  const language = navigator.language || 'en';
  const utterance = new SpeechSynthesisUtterance(words);
  utterance.lang = language;
  const chosen = voice(language);
  if (chosen) {
    utterance.voice = chosen;
  }

  // Where the voice is: the word it says, when it says so, or else how long
  // the words take to say at the usual speed
  let reached = 0;
  let started = 0;
  let timer: number | undefined;
  const seconds = Math.max(1, (words.split(' ').length / WORDS_A_MINUTE) * 60);
  const ended = () => {
    window.clearInterval(timer);
    timer = undefined;
    follow?.end(held.length === 0 && !window.speechSynthesis.pending);
  };
  utterance.onstart = () => {
    started = Date.now();
    follow?.progress(0);
    timer = window.setInterval(() => {
      const guessed = Math.min(0.95, (Date.now() - started) / 1000 / seconds);
      follow?.progress(Math.max(reached, guessed));
    }, 250);
  };
  utterance.onboundary = (event) => {
    reached = Math.max(reached, event.charIndex / words.length);
  };
  utterance.onend = ended;
  utterance.onerror = (event) => {
    window.clearInterval(timer);
    timer = undefined;
    if (event.error === 'not-allowed') {
      // Refused, as the person has not yet pressed or clicked on the page
      hold(words, follow);
    } else {
      ended();
    }
  };
  window.speechSynthesis.speak(utterance);
}

// Stops talking, and forgets anything waiting to be said
export function hush(): void {
  forget();
  if (canSpeak()) {
    window.speechSynthesis.cancel();
  }
}
