import { useEffect, useRef, useState } from 'react';
import {
  answerAiQuestion,
  createAiSession,
  deleteAiSession,
  fetchAiEvents,
  sendAiMessage,
  type AiEvent
} from './api';

interface Entry {
  key: string;
  kind: 'answer' | 'error';
  text: string;
}

interface Question {
  id: string;
  text: string;
  options: string[];
}

export function Workspace() {
  const [sessionId, setSessionId] = useState<string | null>(null);
  const [entries, setEntries] = useState<Entry[]>([]);
  const [question, setQuestion] = useState<Question | null>(null);
  const [prompt, setPrompt] = useState('');
  const [waiting, setWaiting] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  const lastEventId = useRef(0);
  const turnHadMessage = useRef(false);
  const created = useRef<string | null>(null);
  const nextKey = useRef(1);
  const end = useRef<HTMLDivElement>(null);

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
          setProblem('Your AI could not start. Try closing and opening OfficeAssistant again.');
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
      setEntries((current) => [...current, { key: String(nextKey.current++), kind, text }]);
    };

    const handle = (event: AiEvent) => {
      const data = event.data ?? {};
      if (event.name === 'message') {
        if (data.text) {
          turnHadMessage.current = true;
          add('answer', data.text);
        }
      } else if (event.name === 'done') {
        if (!turnHadMessage.current && data.text) {
          add('answer', data.text);
        }
        turnHadMessage.current = false;
        setWaiting(false);
        setQuestion(null);
      } else if (event.name === 'error') {
        add('error', data.message ?? 'Your AI could not answer. Try again.');
        turnHadMessage.current = false;
        setWaiting(false);
        setQuestion(null);
      } else if (event.name === 'question') {
        setQuestion({
          id: String(data.id ?? ''),
          text: data.text ?? 'Your AI needs an answer.',
          options: data.options ?? ['OK']
        });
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
          setProblem('Your AI session ended. Refresh the page to start again.');
        }
      } catch {
        if (!stopped) {
          setProblem('OfficeAssistant could not reach your AI. Trying again.');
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

  useEffect(() => {
    end.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [entries, question]);

  const send = async () => {
    const text = prompt.trim();
    if (!sessionId || !text || waiting || question) {
      return;
    }
    setPrompt('');
    setProblem(null);
    turnHadMessage.current = false;
    setWaiting(true);
    try {
      await sendAiMessage(sessionId, text);
    } catch {
      setWaiting(false);
      setProblem('Your message could not be sent. Try again.');
    }
  };

  const answer = async (option: string) => {
    const current = question;
    if (!sessionId || !current) {
      return;
    }
    setQuestion(null);
    setProblem(null);
    turnHadMessage.current = false;
    setWaiting(true);
    try {
      await answerAiQuestion(sessionId, current.id, option);
    } catch {
      setWaiting(false);
      setProblem('Your answer could not be sent. Try again.');
    }
  };

  return (
    <div className="workspace">
      <section className="card prompt-card">
        <h2>What would you like to build?</h2>
        <p className="detail">Tell your AI what you need. It will build and try it for you.</p>
        <textarea
          className="prompt-input"
          value={prompt}
          onChange={(event) => setPrompt(event.target.value)}
          onKeyDown={(event) => {
            if (event.key === 'Enter' && !event.shiftKey) {
              event.preventDefault();
              void send();
            }
          }}
          placeholder="For example, add a page where customers can book a time."
          aria-label="Your prompt"
          disabled={!sessionId}
        />
        <div className="prompt-actions">
          <button
            type="button"
            className="primary"
            onClick={() => void send()}
            disabled={!sessionId || !prompt.trim() || waiting || !!question}
          >
            Send
          </button>
          {waiting && <span className="detail">Your AI is working…</span>}
        </div>
        {problem && <p className="problem">{problem}</p>}
      </section>

      <section className="card answers-card" aria-live="polite">
        <h2>Your AI</h2>
        <div className="answers-scroll">
          {entries.length === 0 && !question && !waiting && (
            <p className="detail">Your AI's answers will appear here.</p>
          )}
          {entries.map((entry) => (
            <p key={entry.key} className={entry.kind === 'error' ? 'ai-error' : 'ai-answer'}>
              {entry.text}
            </p>
          ))}
          {question && (
            <div className="ai-question">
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
          {waiting && (
            <div className="progress-track" role="progressbar" aria-label="Your AI is working">
              <div className="progress-fill" />
            </div>
          )}
          {question && <p className="detail">Your AI is waiting for your answer.</p>}
          <div ref={end} />
        </div>
      </section>
    </div>
  );
}
