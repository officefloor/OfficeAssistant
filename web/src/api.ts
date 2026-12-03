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
