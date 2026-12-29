import { useEffect, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  fetchAiStatus,
  fetchProjects,
  ProjectRefused,
  retryProjects,
  showAiSignIn,
  startChange,
  type Projects
} from './api';
import { AGENT_NAME, AgentIcon, usingProvider } from './agent';
import { changeFailure } from './failures';
import type { Entry } from './Workspace';
import { projectFailure } from './projects';
import { Workspace } from './Workspace';

// The projects, asked often while one is being set up
export function useProjects() {
  return useQuery({
    queryKey: ['projects'],
    queryFn: fetchProjects,
    refetchInterval: (query) => (query.state.data?.state === 'ready' ? 10000 : 1000)
  });
}

// Seconds since the wait began, so a long wait says how long it has been
function useSeconds(running: boolean): number {
  const [seconds, setSeconds] = useState(0);
  useEffect(() => {
    if (!running) {
      setSeconds(0);
      return;
    }
    const started = Date.now();
    const timer = setInterval(() => setSeconds(Math.floor((Date.now() - started) / 1000)), 1000);
    return () => clearInterval(timer);
  }, [running]);
  return seconds;
}

function ProjectCard({ projects }: { projects: Projects | undefined }) {
  const queryClient = useQueryClient();
  const retry = useMutation({
    mutationFn: retryProjects,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['projects'] })
  });
  const seeding = !projects || projects.state === 'seeding';
  const seconds = useSeconds(seeding);

  return (
    <section className="card" aria-live="polite">
      <h2>Your application</h2>
      {seeding && (
        <div className="checking">
          <p>Setting up your application. This can take a few minutes the first time.</p>
          <div className="progress-track" role="progressbar" aria-label="Setting up your application">
            <div className="progress-fill" />
          </div>
          {seconds >= 10 && <p className="detail">Still working, for {seconds} seconds so far.</p>}
        </div>
      )}
      {projects?.state === 'failed' && (
        <>
          <p className="problem">{projectFailure(projects.reason)}</p>
          <button type="button" onClick={() => retry.mutate()} disabled={retry.isPending}>
            Try again
          </button>
        </>
      )}
    </section>
  );
}

function AiCard() {
  const ai = useQuery({ queryKey: ['ai'], queryFn: fetchAiStatus, refetchInterval: 3000 });
  const signIn = useMutation({ mutationFn: showAiSignIn });

  return (
    <section className="card" aria-live="polite">
      <h2>Getting ready</h2>
      {ai.isPending && (
        <div className="checking">
          <p>Getting Office Assistant ready…</p>
          <div className="progress-track" role="progressbar" aria-label="Getting Office Assistant ready">
            <div className="progress-fill" />
          </div>
        </div>
      )}
      {ai.isError && <p className="problem">Office Assistant is not ready. Start it again.</p>}
      {ai.isSuccess && !ai.data.available && (
        <p className="problem">{ai.data.message ?? 'Office Assistant is not ready. Start it again.'}</p>
      )}
      {ai.isSuccess && ai.data.available && (
        <>
          <div className="ai-identity">
            <AgentIcon className="ai-avatar" />
            <div>
              <p className="ai-name">{AGENT_NAME}</p>
              {usingProvider(ai.data.name) && <p className="ai-using">{usingProvider(ai.data.name)}</p>}
            </div>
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
  const projects = useProjects();
  const queryClient = useQueryClient();
  const active = projects.data?.state === 'ready' ? projects.data.active : null;
  const change = projects.data?.change;
  // What the person asked for after a release, carried into the conversation
  // of the change it starts
  const [carried, setCarried] = useState<string | null>(null);
  // What the conversation showed, by project, kept for the next conversation in it
  const shown = useRef<{ project: string | null; entries: Entry[] }>({ project: null, entries: [] });

  // A new conversation for each project, so the AI works in the one chosen, for
  // each change, so the AI reads its questions, and for building once they are
  // worked through
  if (ai.isSuccess && ai.data.available && ai.data.ready && active) {
    // Releasing keeps the conversation, as it goes back to prototyping if a stage fails
    const building = change?.stage === 'prototyping' || change?.stage === 'releasing';
    // The same project, or the one before it was renamed, as its name is gone
    const before = shown.current.project;
    const continues = before === active || (before !== null && !projects.data!.projects.includes(before));
    const begin = async (text: string) => {
      try {
        await startChange();
      } catch (failure) {
        throw new Error(changeFailure(failure instanceof ProjectRefused ? failure.reason : 'failed'));
      }
      setCarried(text);
      await queryClient.invalidateQueries({ queryKey: ['projects'] });
    };
    return (
      <Workspace
        key={`${active}/${change?.id ?? ''}/${building ? 'building' : 'asking'}`}
        stage={change?.stage ?? null}
        firstBuild={change?.stage === 'prototyping' && change.building === true}
        joining={change?.stage === 'prototyping' && change.joining === true}
        carried={change?.stage === 'released' ? null : carried}
        onCarried={() => setCarried(null)}
        earlier={continues ? shown.current.entries : []}
        onEntries={(entries) => {
          shown.current = { project: active, entries };
        }}
        onStartChange={begin}
      />
    );
  }

  return (
    <div className="welcome-panel">
      <h1>Welcome</h1>
      <p className="lead">
        Office Assistant is your small business's own IT team for its online presence.
        It will build, try and look after your website and applications with you.
      </p>
      <AiCard />
      {!active && <ProjectCard projects={projects.data} />}
    </div>
  );
}
