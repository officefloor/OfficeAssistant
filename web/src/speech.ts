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

// Says the text, after anything already being said
export function say(text: string): void {
  if (!canSpeak()) {
    return;
  }
  // Marks that format the text are not words
  const words = text.replace(/[*_#`>|~]/g, '').replace(/\s+/g, ' ').trim();
  if (!words) {
    return;
  }
  const language = navigator.language || 'en';
  const utterance = new SpeechSynthesisUtterance(words);
  utterance.lang = language;
  const chosen = voice(language);
  if (chosen) {
    utterance.voice = chosen;
  }
  window.speechSynthesis.speak(utterance);
}

// Stops talking, and forgets anything waiting to be said
export function hush(): void {
  if (canSpeak()) {
    window.speechSynthesis.cancel();
  }
}
