import { useEffect, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { fetchAiStatus, fetchStatus, setAiModel, type Folder } from './api';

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

  const name = ai.data.name ?? 'Your AI';
  return (
    <div className="agent">
      <button
        type="button"
        className="agent-button"
        aria-expanded={open}
        aria-haspopup="dialog"
        onClick={onToggle}
      >
        {ai.data.image ? (
          <img className="agent-avatar" src={ai.data.image} alt="" />
        ) : (
          <span className="agent-avatar agent-avatar-fallback" aria-hidden="true">{name.slice(0, 1)}</span>
        )}
        <span className="agent-name">{name}</span>
      </button>
      {open && (
        <div className="agent-menu" role="dialog" aria-label={`${name} settings`}>
          <p className="agent-menu-title">{name}</p>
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

function SettingsMenu({ open, onToggle }: { open: boolean; onToggle: () => void }) {
  const status = useQuery({ queryKey: ['status'], queryFn: fetchStatus });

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
          <p className="detail">Nothing needs changing here yet.</p>
        </div>
      )}
    </div>
  );
}

export function TopBar() {
  const [menu, setMenu] = useState<'agent' | 'settings' | null>(null);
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
      <AgentMenu open={menu === 'agent'} onToggle={() => setMenu(menu === 'agent' ? null : 'agent')} />
      <SettingsMenu open={menu === 'settings'} onToggle={() => setMenu(menu === 'settings' ? null : 'settings')} />
    </div>
  );
}
