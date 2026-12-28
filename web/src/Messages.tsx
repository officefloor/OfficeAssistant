import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { fetchMessages, type LocalMessage } from './api';
import { countNew, frameContent, kindWords, sentWords, subjectWords } from './messages';

function MessagesMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinejoin="round">
      <rect x="3" y="5" width="18" height="14" rx="2" />
      <path d="M3 7l9 6 9-6" />
    </svg>
  );
}

// One message, as the person it is to would see it. Its HTML is in a sandboxed
// frame, so nothing in it can act on Office Assistant or the application
function Shown({ message }: { message: LocalMessage }) {
  return (
    <>
      <div className="message-details">
        <p>To {message.to}</p>
        {message.from && <p>From {message.from}</p>}
        <p>
          {kindWords(message.kind)} sent {sentWords(message.sent)}
        </p>
      </div>
      {message.html ? (
        <>
          <iframe className="message-html" sandbox="" title={subjectWords(message)} srcDoc={frameContent(message.html)} />
          <p className="message-about">Links in this message do nothing here.</p>
        </>
      ) : (
        <div className="message-text">{message.text}</div>
      )}
    </>
  );
}

// The messages the person's application sent while they try it, such as an
// email with a code. Shown only while the application running can send any
export function Messages({ running }: { running: boolean }) {
  const { data } = useQuery({
    queryKey: ['messages'],
    queryFn: fetchMessages,
    refetchInterval: 2000,
    enabled: running
  });
  const [open, setOpen] = useState(false);
  const [showing, setShowing] = useState<string | null>(null);
  const [seen, setSeen] = useState<ReadonlySet<string>>(new Set());

  const messages = data?.messages ?? [];
  const available = running && data?.sends === true;
  const fresh = countNew(messages, seen);

  // Every message in the list is seen while the list is open
  useEffect(() => {
    if (open && fresh > 0) {
      setSeen(new Set(messages.map((message) => message.id)));
    }
  }, [open, fresh, messages]);

  const close = () => {
    setOpen(false);
    setShowing(null);
  };

  useEffect(() => {
    if (!available) {
      close(); // the application stopped, and its messages with it
    }
  }, [available]);

  useEffect(() => {
    if (!open) {
      return;
    }
    const pressed = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        close();
      }
    };
    window.addEventListener('keydown', pressed);
    return () => window.removeEventListener('keydown', pressed);
  }, [open]);

  if (!available) {
    return null;
  }
  const shown = messages.find((message) => message.id === showing);

  return (
    <>
      <button
        type="button"
        className="foot-button messages-button"
        onClick={() => setOpen(true)}
        aria-haspopup="dialog"
        title="See the messages your application sent while you try it, such as emails."
      >
        <MessagesMark />
        <span>Show messages</span>
        {fresh > 0 && !open && (
          <span className="messages-new" aria-label={`${fresh} new`}>
            {fresh}
          </span>
        )}
      </button>
      {open && (
        <div className="removal-backdrop">
          <section className="messages" role="dialog" aria-modal="true" aria-label="Messages">
            <div className="messages-head">
              <h2>{shown ? subjectWords(shown) : 'Messages'}</h2>
              <span>
                {shown && (
                  <button type="button" className="secondary" onClick={() => setShowing(null)}>
                    All messages
                  </button>
                )}{' '}
                <button type="button" className="secondary" onClick={close}>
                  Close
                </button>
              </span>
            </div>
            {shown ? (
              <Shown message={shown} />
            ) : (
              <>
                <p className="message-about">
                  Your application sent these while you try it. They were caught on this computer, so nobody received
                  them. They clear when your application starts again.
                </p>
                {messages.length === 0 && <p>No messages yet.</p>}
                <ul className="messages-list">
                  {messages.map((message) => (
                    <li key={message.id}>
                      <button type="button" onClick={() => setShowing(message.id)}>
                        <span className="message-subject">{subjectWords(message)}</span>
                        <span className="message-about">{sentWords(message.sent)}</span>
                        <span className="message-about">
                          {kindWords(message.kind)} to {message.to}
                        </span>
                      </button>
                    </li>
                  ))}
                </ul>
              </>
            )}
          </section>
        </div>
      )}
    </>
  );
}
