import { useEffect, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  activateProject,
  connectAws,
  disconnectAws,
  fetchAiStatus,
  fetchAws,
  fetchAwsCosts,
  askDomain,
  fetchLive,
  openAwsCosts,
  fetchStatus,
  listRemoval,
  ProjectRefused,
  RemovalRefused,
  setAiModel,
  startProject,
  type Folder
} from './api';
import { awsSignInAs, awsWords } from './aws';
import { AGENT_NAME, AgentIcon, poweredBy } from './agent';
import { liveLink } from './failures';
import { Administrators, AwsAdministrator } from './GoingLive';
import { projectFailure, projectName } from './projects';
import { Removal } from './Removal';
import { removalRefused } from './removal';
import { setReadingAloud, useCanReadAloud, useReadAloud } from './speech';
import { useProjects } from './Welcome';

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

function AgentMenu({ open, onToggle }: { open: boolean; onToggle: () => void }) {
  const ai = useQuery({ queryKey: ['ai'], queryFn: fetchAiStatus, refetchInterval: 3000 });
  const queryClient = useQueryClient();
  const change = useMutation({
    mutationFn: setAiModel,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['ai'] })
  });

  if (!ai.isSuccess || !ai.data.available || !ai.data.ready) {
    return null;
  }

  const credit = poweredBy(ai.data.name);
  return (
    <div className="agent">
      <button
        type="button"
        className="agent-button"
        aria-expanded={open}
        aria-haspopup="dialog"
        onClick={onToggle}
      >
        <AgentIcon className="agent-avatar" />
        <span className="agent-name">{AGENT_NAME}</span>
      </button>
      {open && (
        <div className="agent-menu" role="dialog" aria-label={`${AGENT_NAME} settings`}>
          <p className="agent-menu-title">{AGENT_NAME}</p>
          {credit && <p className="agent-menu-powered">{credit}</p>}
          <p className="agent-menu-status">Signed in</p>
          <label htmlFor="agent-model">Model</label>
          <select
            id="agent-model"
            value={ai.data.model ?? ''}
            onChange={(event) => change.mutate(event.target.value)}
            disabled={change.isPending}
          >
            {(ai.data.models ?? []).map((model) => (
              <option key={model.id} value={model.id}>{model.name}</option>
            ))}
          </select>
          {change.isPending && <p className="detail">Changing the model…</p>}
          {change.isError && <p className="problem">The model could not be changed. Try again.</p>}
          <p className="detail">
            {ai.data.authMode === 'account'
              ? 'Signed in with your account.'
              : ai.data.authMode === 'api_key'
                ? 'Using an API key.'
                : ''}
          </p>
        </div>
      )}
    </div>
  );
}

function ProjectsMenu({ open, onToggle, onDone }: { open: boolean; onToggle: () => void; onDone: () => void }) {
  const projects = useProjects();
  const queryClient = useQueryClient();
  const [starting, setStarting] = useState(false);
  const [typed, setTyped] = useState('');
  const name = projectName(typed);
  const refused = (error: unknown) => projectFailure(error instanceof ProjectRefused ? error.reason : 'failed');
  const done = () => {
    setStarting(false);
    setTyped('');
    onDone();
    void queryClient.invalidateQueries({ queryKey: ['projects'] });
  };
  const choose = useMutation({ mutationFn: activateProject, onSuccess: done });
  const start = useMutation({ mutationFn: startProject, onSuccess: done });

  // Listed only once the first project has its own name
  if (!projects.isSuccess || projects.data.state !== 'ready' || !projects.data.named) {
    return null;
  }
  const active = projects.data.active;

  return (
    <div className="projects">
      <button type="button" className="projects-button" aria-expanded={open} aria-haspopup="dialog" onClick={onToggle}>
        {active}
      </button>
      {open && (
        <div className="projects-menu" role="dialog" aria-label="Your projects">
          <p className="projects-menu-title">Your projects</p>
          <ul className="projects-list">
            {projects.data.projects.map((project) => (
              <li key={project}>
                <button
                  type="button"
                  className={project === active ? 'project current' : 'project'}
                  aria-current={project === active ? 'true' : undefined}
                  disabled={choose.isPending || start.isPending}
                  onClick={() => (project === active ? onDone() : choose.mutate(project))}
                >
                  <span className="mark" aria-hidden="true">{project === active ? '✓' : ''}</span>
                  {project}
                </button>
              </li>
            ))}
          </ul>
          {choose.isError && <p className="problem">{refused(choose.error)}</p>}
          {!starting && (
            <button type="button" className="project-new" onClick={() => setStarting(true)}>
              Start new project
            </button>
          )}
          {starting && (
            <form
              className="project-form"
              onSubmit={(event) => {
                event.preventDefault();
                if (name) {
                  start.mutate(name);
                }
              }}
            >
              <label htmlFor="project-name">Name of the new project</label>
              <input
                id="project-name"
                value={typed}
                autoFocus
                maxLength={60}
                onChange={(event) => setTyped(event.target.value)}
              />
              {name && <p className="detail">It will be named {name}.</p>}
              {start.isError && <p className="problem">{refused(start.error)}</p>}
              <div className="project-form-actions">
                <button type="submit" disabled={!name || start.isPending}>
                  {start.isPending ? 'Starting…' : 'Start'}
                </button>
                <button type="button" className="danger" onClick={() => setStarting(false)}>
                  Cancel
                </button>
              </div>
            </form>
          )}
        </div>
      )}
    </div>
  );
}

function AwsSection({ onDone }: { onDone: () => void }) {
  const queryClient = useQueryClient();
  const aws = useQuery({ queryKey: ['aws'], queryFn: fetchAws, refetchInterval: 3000 });
  const refresh = () => queryClient.invalidateQueries({ queryKey: ['aws'] });
  const connect = useMutation({ mutationFn: connectAws, onSettled: refresh });
  const disconnect = useMutation({ mutationFn: disconnectAws, onSettled: refresh });

  if (!aws.isSuccess) {
    return null;
  }
  const state = aws.data.state;
  return (
    <section className="aws" aria-label="AWS">
      <h3>{state === 'connected' ? 'AWS connected' : 'AWS'}</h3>
      {state === 'root' && !aws.data.administrator ? (
        <AwsAdministrator />
      ) : (
        <p className={state === 'failed' || state === 'ended' || state === 'root' ? 'problem' : 'detail'}>
          {awsWords(aws.data)}
        </p>
      )}
      {awsSignInAs(aws.data) && <p className="detail">{awsSignInAs(aws.data)}</p>}
      {state === 'connecting' && (
        <div className="progress-track" role="progressbar" aria-label="Waiting for you to sign in to AWS">
          <div className="progress-fill" />
        </div>
      )}
      {state === 'connected' || state === 'root' ? (
        <button type="button" className="secondary" disabled={disconnect.isPending} onClick={() => disconnect.mutate()}>
          {disconnect.isPending ? 'Disconnecting…' : 'Disconnect'}
        </button>
      ) : state === 'connecting' ? null : (
        <button type="button" disabled={connect.isPending} onClick={() => connect.mutate()}>
          Connect to AWS
        </button>
      )}
      {connect.isError && <p className="problem">Connecting to AWS could not start. Try again.</p>}
      {state === 'connected' && <AwsCostsLink />}
      {state === 'connected' && <RemoveFromAws onDone={onDone} />}
    </section>
  );
}

// Removes the application from AWS, listing what would go first, so the
// person can start again. Never the AI's to do
function RemoveFromAws({ onDone }: { onDone: () => void }) {
  const queryClient = useQueryClient();
  const list = useMutation({
    mutationFn: listRemoval,
    onSuccess: () => onDone(),
    onSettled: () => queryClient.invalidateQueries({ queryKey: ['removal'] })
  });
  // Another administrator, at any time once live, such as for a person who lost theirs
  const live = useQuery({ queryKey: ['live'], queryFn: fetchLive });
  const [adding, setAdding] = useState(false);
  const ask = useMutation({
    mutationFn: askDomain,
    onSettled: () => queryClient.invalidateQueries({ queryKey: ['live'] })
  });
  // Kept under Advanced, closed each time the menu opens, so it is never pressed by accident
  return (
    <details className="aws-advanced">
      <summary>Advanced</summary>
      {live.data && (
        <>
          <button type="button" className="secondary" onClick={() => setAdding(!adding)} aria-expanded={adding}>
            Add an administrator…
          </button>
          {adding && <Administrators first={false} />}
          <button
            type="button"
            className="secondary"
            disabled={ask.isPending}
            onClick={() => ask.mutate(!live.data?.domainAsked)}
          >
            {live.data.domainAsked ? 'Do not change where it is found' : 'Change where your application is found'}
          </button>
          {live.data.domainAsked && (
            <p className="detail">Your next release will ask where your application is found, before it goes live.</p>
          )}
          {ask.isError && <p className="problem">That could not be done. Try again.</p>}
        </>
      )}
      <p className="detail">
        Removes your application and everything it made from AWS, and its code from this computer, so you can start
        again.
      </p>
      <button type="button" className="danger" disabled={list.isPending} onClick={() => list.mutate()}>
        Remove from AWS…
      </button>
      {list.isError && (
        <p className="problem">{removalRefused(list.error instanceof RemovalRefused ? list.error.reason : 'failed')}</p>
      )}
    </details>
  );
}

// The account's costs, on AWS's own Billing page when only it shows them
function AwsCostsLink() {
  const costs = useQuery({ queryKey: ['awsCosts'], queryFn: fetchAwsCosts, refetchInterval: 10000 });
  const open = useMutation({ mutationFn: openAwsCosts });
  if (costs.data?.status !== 'billing_page') {
    return null;
  }
  return (
    <div className="aws-costs">
      <p className="detail">Your running costs are on AWS's Billing page, where you can also set a spend limit.</p>
      <button type="button" className="secondary" disabled={open.isPending} onClick={() => open.mutate()}>
        See your costs
      </button>
      {open.isError && <p className="problem">AWS's Billing page could not be opened. Try again.</p>}
    </div>
  );
}

function LiveMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
      <path d="M14 4h6v6M20 4l-9 9" />
      <path d="M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5" />
    </svg>
  );
}

// The live application, as everyone sees it, apart from developing and releasing
function LiveSection() {
  const live = useQuery({ queryKey: ['live'], queryFn: fetchLive, refetchInterval: 10000 }).data;
  const address = liveLink(live?.address);
  if (!address) {
    return null;
  }
  return (
    <section className="live" aria-label="Your live application">
      <h3>Your live application</h3>
      <p className="detail">Open it in a new tab, as everyone sees it.</p>
      <a className="live-link" href={address} target="_blank" rel="noopener noreferrer">
        <LiveMark />
        <span>Open live application</span>
      </a>
      <p className="detail live-address">{new URL(address).host}</p>
    </section>
  );
}

function SettingsMenu({ open, onToggle, onDone }: { open: boolean; onToggle: () => void; onDone: () => void }) {
  const status = useQuery({ queryKey: ['status'], queryFn: fetchStatus });
  const readAloud = useReadAloud();
  const canReadAloud = useCanReadAloud();

  return (
    <div className="settings">
      <button
        type="button"
        className="icon-button"
        aria-label="Settings"
        aria-expanded={open}
        aria-haspopup="dialog"
        onClick={onToggle}
      >
        <span className="hamburger" aria-hidden="true">
          <span />
          <span />
          <span />
        </span>
      </button>
      {open && (
        <div className="settings-menu" role="dialog" aria-label="Settings">
          <h2>Settings</h2>
          <label
            className={canReadAloud ? 'read-aloud' : 'read-aloud unsupported'}
            title={canReadAloud ? undefined : 'Reading aloud is not supported in this browser.'}
          >
            <input
              type="checkbox"
              role="switch"
              checked={readAloud && canReadAloud}
              onChange={(event) => setReadingAloud(event.target.checked)}
              disabled={!canReadAloud}
            />
            Read answers aloud
          </label>
          <LiveSection />
          <AwsSection onDone={onDone} />
          <h3>OfficeAssistant is running</h3>
          {status.isPending && (
            <div className="checking">
              <p>Checking OfficeAssistant…</p>
              <div className="progress-track" role="progressbar" aria-label="Checking OfficeAssistant">
                <div className="progress-fill" />
              </div>
            </div>
          )}
          {status.isError && (
            <p className="problem">OfficeAssistant is not answering. Try closing and opening it again.</p>
          )}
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
        </div>
      )}
    </div>
  );
}

export function TopBar() {
  const [menu, setMenu] = useState<'projects' | 'agent' | 'settings' | null>(null);
  const bar = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!menu) {
      return;
    }
    const close = (event: MouseEvent) => {
      if (bar.current && !bar.current.contains(event.target as Node)) {
        setMenu(null);
      }
    };
    document.addEventListener('mousedown', close);
    return () => document.removeEventListener('mousedown', close);
  }, [menu]);

  return (
    <div className="masthead-actions" ref={bar}>
      <ProjectsMenu
        open={menu === 'projects'}
        onToggle={() => setMenu(menu === 'projects' ? null : 'projects')}
        onDone={() => setMenu(null)}
      />
      <AgentMenu open={menu === 'agent'} onToggle={() => setMenu(menu === 'agent' ? null : 'agent')} />
      <SettingsMenu
        open={menu === 'settings'}
        onToggle={() => setMenu(menu === 'settings' ? null : 'settings')}
        onDone={() => setMenu(null)}
      />
      <Removal />
    </div>
  );
}
