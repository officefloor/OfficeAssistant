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
