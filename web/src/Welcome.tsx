import { useMutation, useQuery } from '@tanstack/react-query';
import { fetchAiStatus, showAiSignIn } from './api';
import { Workspace } from './Workspace';

function AiCard() {
  const ai = useQuery({ queryKey: ['ai'], queryFn: fetchAiStatus, refetchInterval: 3000 });
  const signIn = useMutation({ mutationFn: showAiSignIn });

  return (
    <section className="card" aria-live="polite">
      <h2>Getting ready</h2>
      {ai.isPending && (
        <div className="checking">
          <p>Getting OfficeAssistant ready…</p>
          <div className="progress-track" role="progressbar" aria-label="Getting OfficeAssistant ready">
            <div className="progress-fill" />
          </div>
        </div>
      )}
      {ai.isError && <p className="problem">OfficeAssistant is not ready. Start it again.</p>}
      {ai.isSuccess && !ai.data.available && (
        <p className="problem">{ai.data.message ?? 'OfficeAssistant is not ready. Start it again.'}</p>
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
            <p className="ai-name">{ai.data.name ?? 'OfficeAssistant'}</p>
          </div>
          <p className={ai.data.ready ? 'ai-state ok' : 'ai-state problem'}>
            <span className="mark" aria-hidden="true">{ai.data.ready ? '✓' : '!'}</span>
            <span>{ai.data.ready ? 'Signed in' : 'Requires sign in'}</span>
          </p>
          {!ai.data.ready && (
            <div className="sign-in">
              <button type="button" onClick={() => signIn.mutate()} disabled={signIn.isPending}>
                {signIn.isPending ? 'Opening the sign in window…' : 'Sign in'}
              </button>
              {signIn.isSuccess && (
                <p className="detail">
                  The sign in window is opening. Sign in there. This page updates when you are signed in.
                </p>
              )}
              {signIn.isError && <p className="problem">The sign in window could not be opened. Try again.</p>}
              <p className="detail">
                {ai.data.signInHint
                  ?? (ai.data.authMode === 'account'
                    ? 'Sign in with your account.'
                    : ai.data.authMode === 'api_key'
                      ? 'Add an API key.'
                      : '')}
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
  const ai = useQuery({ queryKey: ['ai'], queryFn: fetchAiStatus, refetchInterval: 3000 });

  if (ai.isSuccess && ai.data.available && ai.data.ready) {
    return <Workspace />;
  }

  return (
    <div className="welcome-panel">
      <h1>Welcome</h1>
      <p className="lead">
        OfficeAssistant is your small business's own IT team for its online presence.
        It will build, try and look after your website and applications with you.
      </p>
      <AiCard />
    </div>
  );
}
