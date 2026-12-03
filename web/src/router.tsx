import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { createRootRoute, createRoute, createRouter, Outlet } from '@tanstack/react-router';
import { fetchAiStatus, setAiModel } from './api';
import { Welcome } from './Welcome';

function AgentMenu() {
  const ai = useQuery({ queryKey: ['ai'], queryFn: fetchAiStatus, refetchInterval: 3000 });
  const queryClient = useQueryClient();
  const change = useMutation({
    mutationFn: setAiModel,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['ai'] })
  });
  const [open, setOpen] = useState(false);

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
        onClick={() => setOpen(!open)}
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
              ? 'Signed in with your Claude account.'
              : ai.data.authMode === 'api_key'
                ? 'Using an Anthropic API key.'
                : ''}
          </p>
        </div>
      )}
    </div>
  );
}

// Every page sits inside this frame
const rootRoute = createRootRoute({
  component: () => (
    <div className="page">
      <header className="masthead">
        <span className="masthead-title">OfficeAssistant</span>
        <AgentMenu />
      </header>
      <main>
        <Outlet />
      </main>
    </div>
  )
});

const welcomeRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  component: Welcome
});

export const router = createRouter({ routeTree: rootRoute.addChildren([welcomeRoute]) });

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router;
  }
}
