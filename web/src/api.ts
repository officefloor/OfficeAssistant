// Calls to OfficeAssistant's own back end, on the same origin

export interface Folder {
  path: string;
  writable: boolean;
}

export interface Status {
  version: string;
  java: string;
  home: Folder;
  work: Folder;
}

export async function fetchStatus(): Promise<Status> {
  const response = await fetch('/api/status');
  if (!response.ok) {
    throw new Error(`OfficeAssistant did not answer (${response.status})`);
  }
  return response.json();
}

export interface AiModel {
  id: string;
  name: string;
}

export interface AiStatus {
  available: boolean;
  message: string | null;
  interfaceVersion: string | null;
  provider: string | null;
  name: string | null;
  signInHint: string | null;
  model: string | null;
  modelName: string | null;
  models: AiModel[];
  image: string | null;
  authMode: 'api_key' | 'account' | null;
  ready: boolean;
}

export async function fetchAiStatus(): Promise<AiStatus> {
  const response = await fetch('/api/ai/status');
  if (!response.ok) {
    throw new Error(`Your AI did not answer (${response.status})`);
  }
  return response.json();
}

export async function showAiSignIn(): Promise<void> {
  const response = await fetch('/api/ai/signin', { method: 'POST' });
  if (!response.ok) {
    throw new Error(`Your AI could not show its sign in (${response.status})`);
  }
}

export async function setAiModel(model: string): Promise<void> {
  const response = await fetch('/api/ai/model', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ model })
  });
  if (!response.ok) {
    throw new Error(`Your AI could not change its model (${response.status})`);
  }
}

export interface AiEvent {
  id: number;
  name: string;
  data: {
    text?: string;
    message?: string;
    id?: string;
    options?: string[];
    name?: string;
    state?: string;
  };
}

export interface AiEvents {
  events: AiEvent[];
  last: number;
  closed: boolean;
  lost: boolean;
}

export async function createAiSession(): Promise<string> {
  const response = await fetch('/api/ai/sessions', { method: 'POST' });
  if (!response.ok) {
    throw new Error(`Your AI could not start (${response.status})`);
  }
  return (await response.json()).id;
}

export async function sendAiMessage(session: string, text: string): Promise<void> {
  const response = await fetch('/api/ai/messages', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ session, text })
  });
  if (!response.ok) {
    throw new Error(`Your message could not be sent (${response.status})`);
  }
}

export async function answerAiQuestion(session: string, id: string, answer: string): Promise<void> {
  const response = await fetch('/api/ai/answers', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ session, id, answer })
  });
  if (!response.ok) {
    throw new Error(`Your answer could not be sent (${response.status})`);
  }
}

export async function fetchAiEvents(session: string, after: number): Promise<AiEvents> {
  const response = await fetch(`/api/ai/events?session=${encodeURIComponent(session)}&after=${after}`);
  if (!response.ok) {
    throw new Error(`Your AI did not answer (${response.status})`);
  }
  return response.json();
}

export async function deleteAiSession(session: string): Promise<void> {
  await fetch(`/api/ai/sessions?session=${encodeURIComponent(session)}`, {
    method: 'DELETE',
    keepalive: true
  });
}
