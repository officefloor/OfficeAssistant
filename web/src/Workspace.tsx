import { useEffect, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  answerAiQuestion,
  createAiSession,
  deleteAiSession,
  fetchAiEvents,
  fetchApplication,
  fetchVoiceText,
  openAiConversation,
  sendAiMessage,
  sendVoice,
  AiRefused,
  VoiceProblem,
  type AiEvent,
  type Change
} from './api';
import { answerFailure, applicationFailure, messageFailure, turnFailure } from './failures';
import { hush, isReadingAloud, isSpeaking, say, useHoldingSpeech, type Follow } from './speech';
import { canRecord, startRecording, type Recording } from './voice';

// Longest the person can speak in one go, matching what the back end accepts
const MAX_SPEAKING_SECONDS = 115;

const VOICE_FAILED = 'Your words could not be turned into text. Try again, or type what you need.';

function microphoneProblem(problem: unknown): string {
  const name = problem instanceof DOMException ? problem.name : '';
  if (name === 'NotAllowedError' || name === 'SecurityError') {
    return 'Your browser is not allowing the microphone. Allow it for this page, then press Speak again.';
  }
  if (name === 'NotFoundError' || name === 'OverconstrainedError') {
    return 'No microphone was found. Plug one in, then press Speak again.';
  }
  return 'Your microphone could not be used. Check it works, then press Speak again.';
}

// What the AI is doing, by the OfficeBuild tool it started, so a long wait
// says what is happening
const TOOLS_WORKING: Record<string, string> = {
  build: 'Building your application. This can take a few minutes…',
  check: 'Checking your application. This can take a few minutes…',
  usage: 'Looking at what you tried…'
};

function toolWorking(name: unknown): string {
  return (typeof name === 'string' && Object.hasOwn(TOOLS_WORKING, name))
    ? TOOLS_WORKING[name]
    : 'Working on your application…';
}

// The marks on the big buttons, drawn here, so nothing is added for them
function MicrophoneMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
      <rect x="9" y="2" width="6" height="12" rx="3" />
      <path d="M5 11a7 7 0 0 0 14 0M12 18v4M8 22h8" />
    </svg>
  );
}

function SendMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinejoin="round">
      <path d="M3 11.5 21 3l-8.5 18-2-7.5z" />
      <path d="M10.5 13.5 21 3" />
    </svg>
  );
}

function CancelMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
      <path d="M6 6l12 12M18 6 6 18" />
    </svg>
  );
}

function clock(seconds: number): string {
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
}

export interface Entry {
  key: string;
  kind: 'answer' | 'error';
  text: string;
}

interface Question {
  id: string;
  text: string;
  options: string[];
}

interface WorkspaceProps {
  // The stage of the change, from Git, or null when not known
  stage: Change['stage'] | null;
  // What the person asked for after a release, to send once this conversation starts
  carried: string | null;
  onCarried: () => void;
  // What was shown before a new conversation started in the same project, so
  // the page reads as one conversation
  earlier: Entry[];
  onEntries: (entries: Entry[]) => void;
  // Starts a change after a release, carrying what the person asked for into
  // its conversation. Throws with the words to show when it can not.
  onStartChange: (text: string) => Promise<void>;
}

export function Workspace({ stage, carried, onCarried, earlier, onEntries, onStartChange }: WorkspaceProps) {
  const queryClient = useQueryClient();
  const [sessionId, setSessionId] = useState<string | null>(null);
  const [entries, setEntries] = useState<Entry[]>(earlier);
  const [question, setQuestion] = useState<Question | null>(null);
  // Words carried from before a change started show at once, waiting to be sent
  const [prompt, setPrompt] = useState(carried ?? '');
  const [waiting, setWaiting] = useState(false);
  // What the AI is doing while it runs one of OfficeBuild's tools, or null
  const [working, setWorking] = useState<string | null>(null);
  const [turn, setTurn] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  const [voice, setVoice] = useState<'idle' | 'starting' | 'listening' | 'working'>('idle');
  const [spoken, setSpoken] = useState(0);
  const recording = useRef<Recording | null>(null);
  const mounted = useRef(true);
  const focusPrompt = useRef(false);
  const input = useRef<HTMLTextAreaElement>(null);
  const lastEventId = useRef(0);
  const turnHadMessage = useRef(false);
  const created = useRef<string | null>(null);
  const nextKey = useRef(earlier.length + 1);
  const end = useRef<HTMLDivElement>(null);
  // What is shown, by entry, so reading aloud can follow it down the page
  const shownEntries = useRef(new Map<string, HTMLElement>());
  const questionBox = useRef<HTMLDivElement>(null);
  // Whether the page follows the reading, until the person scrolls themselves
  const following = useRef(true);
  // The prompt of the turn, put aside while the box takes an answer to a question
  const promptAside = useRef('');

  // Follows the reading of what is shown down the page, then shows the box to
  // answer in once nothing else is to be read
  const followReading = (shown: () => HTMLElement | null | undefined): Follow => ({
    progress: (part) => {
      const element = shown();
      if (!following.current || !element) {
        return;
      }
      const box = element.getBoundingClientRect();
      // The words being read sit a little above the middle of the window
      const top = window.scrollY + box.top + box.height * part - window.innerHeight * 0.4;
      if (top > window.scrollY + 8) {
        window.scrollTo({ top, behavior: 'smooth' });
      }
    },
    end: (last) => {
      if (last && following.current) {
        end.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
      }
    }
  });

  // The application, started for the person to try once the AI has answered
  const application = useQuery({
    queryKey: ['application'],
    queryFn: fetchApplication,
    refetchInterval: 1000
  }).data;

  useEffect(() => {
    let cancelled = false;
    createAiSession()
      .then((id) => {
        if (cancelled) {
          void deleteAiSession(id);
          return;
        }
        created.current = id;
        setSessionId(id);
      })
      .catch(() => {
        if (!cancelled) {
          setProblem('OfficeAssistant could not start. Try closing and opening it again.');
        }
      });
    return () => {
      cancelled = true;
      const id = created.current;
      created.current = null;
      if (id) {
        void deleteAiSession(id);
      }
    };
  }, []);

  useEffect(() => {
    if (!sessionId) {
      return;
    }
    let stopped = false;

    const add = (kind: Entry['kind'], text: string) => {
      const key = String(nextKey.current++);
      setEntries((current) => [...current, { key, kind, text }]);
      if (isReadingAloud()) {
        following.current = true;
        say(text, followReading(() => shownEntries.current.get(key)));
      }
    };

    const handle = (event: AiEvent) => {
      const data = event.data ?? {};
      if (event.name === 'message') {
        if (data.text) {
          turnHadMessage.current = true;
          add('answer', data.text);
          // What it says next follows the tool, so it is no longer doing that
          setWorking(null);
        }
      } else if (event.name === 'tool') {
        setWorking(toolWorking(data.name));
      } else if (event.name === 'done') {
        if (!turnHadMessage.current && data.text) {
          add('answer', data.text);
        }
        // The turn may have written the requirements, which moves the change on
        void queryClient.invalidateQueries({ queryKey: ['projects'] });
        turnHadMessage.current = false;
        setWaiting(false);
        setQuestion(null);
        // It has answered, so the box is ready for the next prompt
        setPrompt('');
        setTurn(false);
      } else if (event.name === 'error') {
        add('error', turnFailure(data.reason));
        turnHadMessage.current = false;
        setWaiting(false);
        setQuestion(null);
        // The prompt stays, so the person can send it again
        setTurn(false);
      } else if (event.name === 'question') {
        const asked = data.text ?? 'OfficeAssistant needs an answer.';
        setQuestion({ id: String(data.id ?? ''), text: asked, options: data.options ?? ['OK'] });
        // The box takes the person's own answer, so the prompt is put aside until answered
        setPrompt((current) => {
          promptAside.current = current;
          return '';
        });
        if (isReadingAloud()) {
          following.current = true;
          say(asked, followReading(() => questionBox.current));
        }
        setWaiting(false);
      }
    };

    const poll = async () => {
      try {
        const answer = await fetchAiEvents(sessionId, lastEventId.current);
        if (stopped) {
          return;
        }
        lastEventId.current = answer.last;
        for (const event of answer.events) {
          handle(event);
        }
        if (answer.lost) {
          setProblem('Your session ended. Refresh the page to start again.');
        }
      } catch {
        if (!stopped) {
          setProblem('OfficeAssistant is not answering. Trying again.');
        }
      }
    };

    void poll();
    const timer = window.setInterval(poll, 1000);
    return () => {
      stopped = true;
      window.clearInterval(timer);
    };
  }, [sessionId]);

  // What the person asked for after a release, now its change has started.
  // Otherwise, while the questions are worked through, the AI asks the first
  // one, so the person never has to start them.
  useEffect(() => {
    if (sessionId && carried) {
      onCarried();
      setPrompt(carried);
      void submit(carried);
    } else if (sessionId && (stage === 'new' || stage === 'gathering')) {
      void openConversation();
    }
  }, [sessionId]);

  useEffect(() => {
    onEntries(entries);
  }, [entries]);

  // A wait that ends, by an answer, a question or a failure, ends what the AI was doing
  useEffect(() => {
    if (!waiting) {
      setWorking(null);
    }
  }, [waiting]);

  // Shows what is new, down to the box to answer in. While it is read aloud,
  // the page follows the reading instead.
  useEffect(() => {
    if (!(isReadingAloud() && isSpeaking())) {
      end.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
    }
  }, [entries, question, application?.state]);

  // The person scrolling themselves stops the page following the reading
  useEffect(() => {
    const stop = () => {
      following.current = false;
    };
    window.addEventListener('wheel', stop, { passive: true });
    window.addEventListener('touchmove', stop, { passive: true });
    return () => {
      window.removeEventListener('wheel', stop);
      window.removeEventListener('touchmove', stop);
    };
  }, []);

  // Let go of the microphone when the page is left
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      hush();
      recording.current?.cancel();
      recording.current = null;
    };
  }, []);


  const speak = async () => {
    if (voice !== 'idle') {
      return;
    }
    // Stop talking, so the microphone hears only the person
    hush();
    setProblem(null);
    setSpoken(0);
    setVoice('starting');
    try {
      const started = await startRecording();
      if (!mounted.current) {
        started.cancel();
        return;
      }
      recording.current = started;
      setVoice('listening');
    } catch (failure) {
      if (mounted.current) {
        setVoice('idle');
        setProblem(microphoneProblem(failure));
      }
    }
  };

  // Throws away what was said, sending nothing, so the person can start again
  const cancelSpeaking = () => {
    recording.current?.cancel();
    recording.current = null;
    setSpoken(0);
    setVoice('idle');
  };

  const stopSpeaking = async () => {
    const current = recording.current;
    if (!current) {
      return;
    }
    recording.current = null;
    setVoice('working');
    let text = '';
    try {
      const samples = await current.stop();
      const id = await sendVoice(samples, navigator.language ?? '');
      for (;;) {
        const answer = await fetchVoiceText(id);
        if (!mounted.current) {
          return;
        }
        if (answer.state === 'done') {
          text = (answer.text ?? '').trim();
          break;
        }
        if (answer.state === 'failed') {
          throw new VoiceProblem(answer.message ?? VOICE_FAILED);
        }
        await new Promise((resolve) => window.setTimeout(resolve, 500));
      }
    } catch (failure) {
      if (mounted.current) {
        setProblem(failure instanceof VoiceProblem ? failure.message : VOICE_FAILED);
      }
    }
    if (mounted.current) {
      setVoice('idle');
      if (text) {
        // Show the person their words, and send them
        setPrompt(text);
        await submit(text);
      }
    }
  };

  // Once the AI has answered, put the person back in the box for the next
  // prompt. The page is left where it is, so reading aloud can follow the
  // answer down to the box, rather than jumping past it.
  useEffect(() => {
    if (turn) {
      focusPrompt.current = true;
    } else if (focusPrompt.current) {
      focusPrompt.current = false;
      input.current?.focus({ preventScroll: true });
    }
  }, [turn]);

  // Count the seconds while listening, and stop before it is too long to send
  useEffect(() => {
    if (voice !== 'listening') {
      return;
    }
    const timer = window.setInterval(() => setSpoken((seconds) => seconds + 1), 1000);
    return () => window.clearInterval(timer);
  }, [voice]);

  useEffect(() => {
    if (voice === 'listening' && spoken >= MAX_SPEAKING_SECONDS) {
      void stopSpeaking();
    }
  }, [voice, spoken]);

  // Sends the prompt. It stays in the box until the AI has answered. While the
  // AI waits on a question, it is the person's own answer to it.
  const submit = async (text: string) => {
    if (question && text) {
      await answer(text);
      return;
    }
    if (!sessionId || !text || turn) {
      return;
    }
    hush();
    setProblem(null);
    turnHadMessage.current = false;
    setTurn(true);
    setWaiting(true);
    if (stage === 'released') {
      // A new change, whose questions start a new conversation, which sends this
      try {
        await onStartChange(text);
      } catch (failure) {
        if (mounted.current) {
          setWaiting(false);
          setTurn(false);
          setProblem(failure instanceof Error ? failure.message : 'Your change could not be started. Try again.');
        }
      }
      return;
    }
    try {
      await sendAiMessage(sessionId, text);
    } catch (failure) {
      setWaiting(false);
      setTurn(false);
      setProblem(messageFailure(failure instanceof AiRefused ? failure.status : 0));
    }
  };

  // Opens the conversation, showing it is working until the first question comes
  const openConversation = async () => {
    if (!sessionId || turn) {
      return;
    }
    turnHadMessage.current = false;
    setTurn(true);
    setWaiting(true);
    try {
      await openAiConversation(sessionId);
    } catch (failure) {
      setWaiting(false);
      setTurn(false);
      setProblem(messageFailure(failure instanceof AiRefused ? failure.status : 0));
    }
  };

  const send = async () => {
    if (voice === 'idle') {
      await submit(prompt.trim());
    }
  };

  // Answers the AI's question, with an option or the person's own words
  const answer = async (option: string) => {
    const current = question;
    if (!sessionId || !current) {
      return;
    }
    hush();
    setQuestion(null);
    // The turn's prompt again, which stays until the AI has answered
    setPrompt(promptAside.current);
    setProblem(null);
    turnHadMessage.current = false;
    setWaiting(true);
    try {
      await answerAiQuestion(sessionId, current.id, option);
    } catch (failure) {
      setWaiting(false);
      setProblem(answerFailure(failure instanceof AiRefused ? failure.status : 0));
    }
  };

  const speaking = voice === 'listening';
  const recordable = canRecord();
  const holdingSpeech = useHoldingSpeech();
  // Nothing can be sent: no conversation yet, the AI is working and asks
  // nothing, or carried words are being sent
  const blocked = !sessionId || (turn && !question) || carried !== null;
  // The big button sends once there is something typed, or while listening,
  // and always where the browser can not record
  const sending = speaking || !recordable || prompt.trim() !== '';

  return (
    <section className="card workspace">
      {/* A browser lets a page talk only once the person has pressed on it.
          Pressing this is that press, so the reading starts, and it goes. */}
      {holdingSpeech && (
        <button type="button" className="start-reading">
          Click to start
        </button>
      )}
      <div className="workspace-answers" aria-live="polite">
        <div className="answers">
          {entries.length === 0 && !question && !waiting && (
            <p className="detail">OfficeAssistant's answers will appear here.</p>
          )}
          {entries.map((entry) => (
            <p
              key={entry.key}
              ref={(shown) => {
                if (shown) {
                  shownEntries.current.set(entry.key, shown);
                } else {
                  shownEntries.current.delete(entry.key);
                }
              }}
              className={entry.kind === 'error' ? 'ai-error' : 'ai-answer'}
            >
              {entry.text}
            </p>
          ))}
          {question && (
            <div className="ai-question" ref={questionBox}>
              <p>{question.text}</p>
              <div className="ai-options">
                {question.options.map((option) => (
                  <button key={option} type="button" onClick={() => void answer(option)}>
                    {option}
                  </button>
                ))}
              </div>
            </div>
          )}
          {waiting && working && <p className="detail ai-working">{working}</p>}
          {waiting && (
            <div className="progress-track" role="progressbar" aria-label="OfficeAssistant is working">
              <div className="progress-fill" />
            </div>
          )}
          {!turn && application?.state === 'starting' && (
            <div className="application-state">
              <p className="detail">Starting your application, so you can try it…</p>
              <div className="progress-track" role="progressbar" aria-label="Starting your application">
                <div className="progress-fill" />
              </div>
            </div>
          )}
          {!turn && application?.state === 'running' && (
            <p className="detail application-state">
              Your application is open in its own window. Try it, then say what to change.
            </p>
          )}
          {!turn && application?.state === 'failed' && (
            <p className="ai-error application-state">{applicationFailure(application.reason)}</p>
          )}
          {question && (
            <p className="detail">
              OfficeAssistant is waiting for your answer. Choose one above, or type or say your own below.
            </p>
          )}
        </div>
      </div>

      <div className="workspace-prompt">
        {/* One bar across the foot: the box, then one big button. It is Speak
            while the box is empty, and Send once there is something to send.
            While listening it is Send, right under the pointer that pressed
            Speak, with Cancel beside it. */}
        <div className="prompt-bar">
        <textarea
          ref={input}
          className="prompt-input"
          value={prompt}
          onChange={(event) => setPrompt(event.target.value)}
          onKeyDown={(event) => {
            if (event.key === 'Enter' && !event.shiftKey) {
              event.preventDefault();
              void send();
            }
          }}
          placeholder={
            question ? 'Type your own answer.' : 'For example, add a page where customers can book a time.'
          }
          aria-label="Your prompt"
          disabled={blocked || voice !== 'idle'}
        />
          {speaking && (
            <button type="button" className="bar-button" onClick={cancelSpeaking}>
              <CancelMark />
              <span>Cancel</span>
            </button>
          )}
          <button
            type="button"
            className="bar-button primary"
            onClick={() => void (speaking ? stopSpeaking() : sending ? send() : speak())}
            disabled={!speaking && (blocked || voice !== 'idle' || (sending && !prompt.trim()))}
          >
            {sending ? <SendMark /> : <MicrophoneMark />}
            <span>{sending ? 'Send' : 'Speak'}</span>
          </button>
        </div>
        <div className="voice" aria-live="polite">
          {voice === 'starting' && <p className="detail">Getting your microphone ready…</p>}
          {speaking && (
            <p className="detail">
              <span className="listening-mark" aria-hidden="true" />
              Listening. {clock(spoken)}. Press Send when you have finished, or Cancel to start again.
            </p>
          )}
          {voice === 'working' && (
            <>
              <p className="detail">Turning your words into text. They will appear in the box above.</p>
              <div className="progress-track" role="progressbar" aria-label="Turning your words into text">
                <div className="progress-fill" />
              </div>
            </>
          )}
          {waiting && voice === 'idle' && <p className="detail">OfficeAssistant is working…</p>}
        </div>
        {problem && <p className="problem">{problem}</p>}
        {stage === 'prototyping' && (
          <div className="release">
            {/* Pressed only once the release run is built: when the change has
                built, the application is running, and the AI is not working */}
            <button type="button" disabled title="Releasing is not yet available.">
              Release
            </button>
          </div>
        )}
      </div>
      {/* The foot of the page, so what is new is shown down to the box to answer in */}
      <div ref={end} />
    </section>
  );
}
