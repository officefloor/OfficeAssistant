import { useMutation, useQuery } from '@tanstack/react-query';
import { fetchAiStatus, fetchStatus, showAiSignIn, type Folder } from './api';

function FolderCheck({ name, folder }: { name: string; folder: Folder }) {
  return (
    <li className={folder.writable ? 'ok' : 'problem'}>
      <span className="mark" aria-hidden="true">{folder.writable ? '✓' : '!'}</span>
      <span>
        {folder.writable ? `${name} are kept safely.` : `${name} cannot be kept. They will be lost when OfficeAssistant restarts.`}
        <span className="detail">{folder.path}</span>
      </span>
    </li>
  );
}

function AiCard() {
  const ai = useQuery({ queryKey: ['ai'], queryFn: fetchAiStatus, refetchInterval: 3000 });
  const signIn = useMutation({ mutationFn: showAiSignIn });

  return (
    <section className="card" aria-live="polite">
      <h2>Your AI</h2>
      {ai.isPending && (
        <div className="checking">
          <p>Checking your AI…</p>
          <div className="progress-track" role="progressbar" aria-label="Checking your AI">
            <div className="progress-fill" />
          </div>
        </div>
      )}
      {ai.isError && <p className="problem">Your AI is not answering. Start OfficeAssistant again.</p>}
      {ai.isSuccess && !ai.data.available && (
        <p className="problem">{ai.data.message ?? 'Your AI is not answering. Start OfficeAssistant again.'}</p>
      )}
      {ai.isSuccess && ai.data.available && (
        <>
          <div className="ai-identity">
            {ai.data.image ? (
              <img className="ai-avatar" src={ai.data.image} alt="" />
            ) : (
              <span className="ai-avatar agent-avatar-fallback" aria-hidden="true">
                {(ai.data.name ?? 'A').slice(0, 1)}
              </span>
            )}
            <p className="ai-name">{ai.data.name ?? 'Your AI'}</p>
          </div>
          <p className={ai.data.ready ? 'ai-state ok' : 'ai-state problem'}>
            <span className="mark" aria-hidden="true">{ai.data.ready ? '✓' : '!'}</span>
            <span>{ai.data.ready ? 'Signed in' : 'Requires sign in'}</span>
          </p>
          {!ai.data.ready && (
            <div className="sign-in">
              <button type="button" onClick={() => signIn.mutate()} disabled={signIn.isPending}>
                {signIn.isPending ? 'Opening the AI window…' : 'Sign in'}
              </button>
              {signIn.isSuccess && (
                <p className="detail">
                  The AI window is opening. Sign in there. This page updates when you are signed in.
                </p>
              )}
              {signIn.isError && <p className="problem">The AI window could not be opened. Try again.</p>}
              <p className="detail">
                {ai.data.authMode === 'account'
                  ? 'Sign in with your Claude account.'
                  : ai.data.authMode === 'api_key'
                    ? 'Add an Anthropic API key.'
                    : ''}
              </p>
              <p className="detail">Nothing can be built until you are signed in.</p>
            </div>
          )}
        </>
      )}
    </section>
  );
}

export function Welcome() {
  const status = useQuery({ queryKey: ['status'], queryFn: fetchStatus });

  return (
    <>
      <h1>Welcome</h1>
      <p className="lead">
        OfficeAssistant is your small business's own IT team for its online presence.
        It will build, try and look after your website and applications with you.
      </p>

      <AiCard />

      <section className="card" aria-live="polite">
        <h2>OfficeAssistant is running</h2>
        {status.isPending && (
          <div className="checking">
            <p>Checking OfficeAssistant…</p>
            <div className="progress-track" role="progressbar" aria-label="Checking OfficeAssistant">
              <div className="progress-fill" />
            </div>
          </div>
        )}
        {status.isError && <p className="problem">OfficeAssistant is not answering. Try closing and opening it again.</p>}
        {status.isSuccess && (
          <ul className="checks">
            <li className="ok">
              <span className="mark" aria-hidden="true">✓</span>
              <span>
                OfficeAssistant is running.
                <span className="detail">Version {status.data.version}, on Java {status.data.java}</span>
              </span>
            </li>
            <FolderCheck name="Your settings" folder={status.data.home} />
            <FolderCheck name="Your applications" folder={status.data.work} />
          </ul>
        )}
      </section>
    </>
  );
}
