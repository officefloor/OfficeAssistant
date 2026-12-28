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
    throw new Error(`Office Assistant did not answer (${response.status})`);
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
  authMode: 'api_key' | 'account' | null;
  ready: boolean;
}

export async function fetchAiStatus(): Promise<AiStatus> {
  const response = await fetch('/api/ai/status');
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
  return response.json();
}

export async function showAiSignIn(): Promise<void> {
  const response = await fetch('/api/ai/signin', { method: 'POST' });
  if (!response.ok) {
    throw new Error(`The sign in could not be shown (${response.status})`);
  }
}

export async function setAiModel(model: string): Promise<void> {
  const response = await fetch('/api/ai/model', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ model })
  });
  if (!response.ok) {
    throw new Error(`The model could not be changed (${response.status})`);
  }
}

export interface AiEvent {
  id: number;
  name: string;
  data: {
    text?: string;
    reason?: string;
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
    throw new Error(`Office Assistant could not start (${response.status})`);
  }
  return (await response.json()).id;
}

// The AI would not take a request. Only the status says why.
export class AiRefused extends Error {
  constructor(readonly status: number) {
    super(`The AI answered ${status}`);
  }
}

export async function sendAiMessage(session: string, text: string): Promise<void> {
  const response = await fetch('/api/ai/messages', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ session, text })
  });
  if (!response.ok) {
    throw new AiRefused(response.status);
  }
}

// Asks the AI to look at files the person just gave, in OfficeAssistant's own words
export async function sendExamplesMessage(session: string, examples: string[]): Promise<void> {
  const response = await fetch('/api/ai/messages', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ session, examples })
  });
  if (!response.ok) {
    throw new AiRefused(response.status);
  }
}

// Opens the conversation for the person, so the AI asks its first question
export async function openAiConversation(session: string): Promise<void> {
  const response = await fetch('/api/ai/messages', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ session, opening: true })
  });
  if (!response.ok) {
    throw new AiRefused(response.status);
  }
}

export async function answerAiQuestion(session: string, id: string, answer: string): Promise<void> {
  const response = await fetch('/api/ai/answers', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ session, id, answer })
  });
  if (!response.ok) {
    throw new AiRefused(response.status);
  }
}

export async function fetchAiEvents(session: string, after: number): Promise<AiEvents> {
  const response = await fetch(`/api/ai/events?session=${encodeURIComponent(session)}&after=${after}`);
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
  return response.json();
}

export async function deleteAiSession(session: string): Promise<void> {
  await fetch(`/api/ai/sessions?session=${encodeURIComponent(session)}`, {
    method: 'DELETE',
    keepalive: true
  });
}

// The web server accepts only small requests, so a recording is sent in parts
const VOICE_PART = 512 * 1024;

export interface VoiceText {
  state: 'receiving' | 'working' | 'done' | 'failed';
  text: string | null;
  message: string | null;
}

// Thrown with a message that is plain enough to show the person
export class VoiceProblem extends Error {}

async function voiceProblem(response: Response): Promise<VoiceProblem> {
  try {
    const message = (await response.json()).message;
    if (typeof message === 'string' && message) {
      return new VoiceProblem(message);
    }
  } catch {
    // Not an answer of ours, so say the usual
  }
  return new VoiceProblem('Your words could not be turned into text. Try again, or type what you need.');
}

// Sends the samples of a recording, and gives its identifier to ask for the text
export async function sendVoice(samples: ArrayBuffer, language: string): Promise<string> {
  let recording: string | null = null;
  let sent = 0;
  do {
    const part = samples.slice(sent, sent + VOICE_PART);
    sent += part.byteLength;
    const query = new URLSearchParams({ language, last: String(sent >= samples.byteLength) });
    if (recording) {
      query.set('recording', recording);
    }
    const response: Response = await fetch(`/api/voice?${query}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/octet-stream' },
      body: part
    });
    if (!response.ok) {
      throw await voiceProblem(response);
    }
    recording = (await response.json()).id;
  } while (sent < samples.byteLength);
  return recording as string;
}

export async function fetchVoiceText(recording: string): Promise<VoiceText> {
  const response = await fetch(`/api/voice?recording=${encodeURIComponent(recording)}`);
  if (!response.ok) {
    throw await voiceProblem(response);
  }
  return response.json();
}

// The person's projects. Only the state and reasons say what happened.
export interface Projects {
  state: 'ready' | 'seeding' | 'failed';
  reason: string | null;
  active: string | null;
  projects: string[];
  named: boolean;
  // The change under way in the project worked on, known from its Git status
  change: Change | null;
}

export interface Change {
  stage: 'new' | 'gathering' | 'prototyping' | 'releasing' | 'released';
  id: string | null;
  // Its requirements are taken with nothing yet built from them
  building?: boolean;
  // main moved on in a way that could not be joined with it by itself, so the AI joins them
  joining?: boolean;
}

// The person's application, run for them to try after each turn
export interface Application {
  state: 'stopped' | 'starting' | 'running' | 'failed';
  reason: string | null;
}

export async function fetchApplication(): Promise<Application> {
  const response = await fetch('/api/application');
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
  return response.json();
}

// A message the application sent someone while running on this computer, caught
// so nobody received it
export interface LocalMessage {
  id: string;
  // How it reaches the person, such as 'email'
  kind: string;
  to: string;
  from?: string;
  subject?: string;
  // Milliseconds since the epoch
  sent: number;
  text?: string;
  html?: string;
}

export interface LocalMessages {
  // Whether the running application can send messages
  sends: boolean;
  messages: LocalMessage[];
}

export async function fetchMessages(): Promise<LocalMessages> {
  const response = await fetch('/api/application/messages');
  if (!response.ok) {
    throw new Error(`The messages could not be read (${response.status})`);
  }
  return response.json();
}

// How far the application's tests have got, as OfficeBuild runs them
export interface TestRun {
  // Each run of the tests, or null before the first
  run: string | null;
  // 'before' while the tests run against the app as it was before the change
  kind: 'change' | 'before' | null;
  state: 'running' | 'passed' | 'failed' | null;
  // Tests whose total is known from the start, once they start
  known: { total: number; passed: number; failed: number; skipped: number } | null;
  // Tests counted as they run, as their total is not known
  counted: { passed: number; failed: number } | null;
}

export async function fetchTests(): Promise<TestRun> {
  const response = await fetch('/api/tests');
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
  return response.json();
}

// Opens the application's window, or brings it in front if open
export async function showApplication(): Promise<void> {
  const response = await fetch('/api/application/window', { method: 'POST' });
  if (!response.ok) {
    throw new Error(`The application's window could not be opened (${response.status})`);
  }
}

// Opens the web window, where the AI goes on the internet and the person sees it go
export async function openWeb(): Promise<void> {
  const response = await fetch('/api/web', { method: 'POST' });
  if (!response.ok) {
    throw new Error(`The web window could not be opened (${response.status})`);
  }
}

export async function fetchProjects(): Promise<Projects> {
  const response = await fetch('/api/projects');
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
  return response.json();
}

// A project could not be started or chosen. Only the reason says why.
export class ProjectRefused extends Error {
  constructor(readonly reason: string) {
    super(`The project was refused: ${reason}`);
  }
}

async function postProject(path: string, name: string): Promise<void> {
  const response = await fetch(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name })
  });
  if (!response.ok) {
    let reason = 'failed';
    try {
      reason = (await response.json()).reason ?? 'failed';
    } catch {
      // No reason given
    }
    throw new ProjectRefused(reason);
  }
}

export async function startProject(name: string): Promise<void> {
  await postProject('/api/projects', name);
}

export async function activateProject(name: string): Promise<void> {
  await postProject('/api/projects/active', name);
}

// Starts a change after a release. One already started is taken as started.
export async function startChange(): Promise<void> {
  const response = await fetch('/api/changes', { method: 'POST' });
  if (!response.ok && response.status !== 409) {
    let reason = 'failed';
    try {
      reason = (await response.json()).reason ?? 'failed';
    } catch {
      // No reason given
    }
    throw new ProjectRefused(reason);
  }
}

export async function retryProjects(): Promise<void> {
  const response = await fetch('/api/projects/retry', { method: 'POST' });
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
}

// The release run of the change being prototyped. Only the stage, the outcome
// and the fixed status say what happened.
// What Release waits for: what went live taken into the prototype, or the
// application removed from AWS
export type ReleaseWaiting = 'taking_in' | 'removing_from_aws';

export interface Release {
  // Number of the run, so each is seen once
  run: number;
  stage: 'tests' | 'clean_code' | 'review' | 'security' | 'going_live' | 'ready' | null;
  // Try of the stage, from 1, while running
  attempt: number;
  // 'ready' waits in final review, 'needs_aws' waits for AWS to go live, and
  // 'live' went live once secured
  outcome: 'none' | 'running' | 'ready' | 'needs_aws' | 'live' | 'went_back' | 'paused' | 'cancelling' | 'cancelled';
  status: string | null;
  // What OfficeAssistant last said while releasing
  message: string | null;
  // While running: what is being done, a tool the AI started, 'checking' or
  // 'starting', or null while the AI works otherwise
  doing: string | null;
  // All the AI said in the latest run, in order, each shown in the conversation as it is said
  said: string[];
  // While running: the seconds this try has taken
  seconds: number;
  // While deploying: how many of the parts AWS is making are made, or null
  parts?: { done: number; of: number } | null;
  // While AWS sets up the application: how many of its parts are made, or null
  deploying?: { done: number; of: number } | null;
  // While going live: whether the AI is answering the person's Get Advice
  advising?: boolean;
  // What Release waits for before it may be pressed, or null
  waiting?: ReleaseWaiting | null;
  // While running: the seconds the stage has taken in this run, all its tries together
  stageSeconds?: number;
  // While running: the seconds this run has taken
  runSeconds?: number;
}

// Why advice could not be asked for: 'not_going_live', 'advising' or 'failed'
export class AdviceRefused extends Error {
  constructor(readonly reason: string) {
    super(reason);
  }
}

// Asks the AI for advice while going live, typed or spoken. Its answer is shown
// with what the release says.
export async function askAdvice(text: string): Promise<void> {
  const response = await fetch('/api/release/advice', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ text })
  });
  if (response.status === 409 || response.status === 400) {
    const body = (await response.json().catch(() => ({}))) as { reason?: string };
    throw new AdviceRefused(body.reason ?? 'failed');
  } else if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
}

// The person chose the Region the application runs in, as going live waits for it
export async function chooseRegion(region: string): Promise<void> {
  const response = await fetch('/api/release/region', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ region })
  });
  if (!response.ok) {
    throw new Error(`The Region was not chosen (${response.status})`);
  }
}

// Where the application is live, and whether its first administrator is still
// to be added, or null when not live
export interface Live {
  address: string | null;
  administratorNeeded: boolean;
  // Whether the next release asks again where the application is found
  domainAsked: boolean;
}

export async function fetchLive(): Promise<Live | null> {
  const response = await fetch('/api/release/live');
  if (!response.ok) {
    return null;
  }
  const live: { address?: unknown; administratorNeeded?: unknown; domainAsked?: unknown } = await response.json();
  return {
    address: typeof live.address === 'string' ? live.address : null,
    administratorNeeded: live.administratorNeeded === true,
    domainAsked: live.domainAsked === true
  };
}

// A secret, or file, of a service outside AWS that going live is paused for
export interface SecretNeed {
  component: string;
  id: string;
  kind: 'secret' | 'file';
  description: string;
}

export async function fetchSecrets(): Promise<SecretNeed[]> {
  const response = await fetch('/api/release/secrets');
  if (!response.ok) {
    return [];
  }
  const answer: { needs?: unknown } = await response.json();
  return Array.isArray(answer.needs) ? (answer.needs as SecretNeed[]) : [];
}

// A secret could not be saved. The reason says why, and for one not valid,
// the message in plain words, never quoting what was given.
export class SecretRefused extends Error {
  constructor(readonly reason: string, readonly said: string | null) {
    super(`The secret was not saved (${reason})`);
  }
}

// Reads a file as Base64, to send it in JSON
async function base64(file: Blob): Promise<string> {
  const bytes = new Uint8Array(await file.arrayBuffer());
  let binary = '';
  for (let i = 0; i < bytes.length; i += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  }
  return btoa(binary);
}

// Where the application is found: a domain bought through AWS, one the person
// has, or the address AWS gives
export type DomainChoiceKind = 'buy' | 'bring' | 'none' | 'keep';

export interface DomainChosen {
  status: 'ready' | 'cloudfront' | 'not_bought' | 'name_servers';
  domain?: string;
  address?: string;
  nameServers: string[];
}

// Has the next release ask again where the live application is found, or no longer
export async function askDomain(ask: boolean): Promise<void> {
  const response = await fetch('/api/release/domain/ask', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ ask })
  });
  if (!response.ok) {
    throw new Error(`Changing where it is found was not kept (${response.status})`);
  }
}

// The domain could not be chosen. The reason says why
export class DomainRefused extends Error {
  constructor(readonly reason: string) {
    super(`The domain was not chosen (${reason})`);
  }
}

// Chooses where the application is found, kept with its code
export async function chooseDomain(choice: DomainChoiceKind, domain: string): Promise<DomainChosen> {
  const response = await fetch('/api/release/domain', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ choice, domain })
  });
  if (!response.ok) {
    let answer: { reason?: string } = {};
    try {
      answer = await response.json();
    } catch {
      // The reason is not known
    }
    throw new DomainRefused(answer.reason ?? 'failed');
  }
  return (await response.json()) as DomainChosen;
}

// Saves a secret typed, or a file given, straight to the person's AWS account
export async function provideSecret(need: SecretNeed, given: { secret?: string; file?: Blob }): Promise<void> {
  const body: Record<string, string> = { component: need.component, need: need.id };
  if (given.secret !== undefined) {
    body.secret = given.secret;
  }
  if (given.file !== undefined) {
    body.file = await base64(given.file);
  }
  const response = await fetch('/api/release/secret', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body)
  });
  if (!response.ok) {
    let answer: { reason?: string; message?: string } = {};
    try {
      answer = await response.json();
    } catch {
      // The reason is not known
    }
    throw new SecretRefused(answer.reason ?? 'failed', answer.message ?? null);
  }
}

// A way the live application has of making an administrator, as its plug ins
// declare it: fields typed here, or signing in through the web window
export interface AdministratorField {
  name: string;
  label: string;
  secret: boolean;
}

export interface AdministratorWay {
  id: string;
  label: string;
  signIn: boolean;
  fields: AdministratorField[];
}

export interface AdministratorWays {
  status: string;
  ways: AdministratorWay[];
}

export async function fetchAdministratorWays(): Promise<AdministratorWays> {
  const response = await fetch('/api/release/administrator/ways');
  if (!response.ok) {
    return { status: 'failed', ways: [] };
  }
  const answer: { status?: unknown; ways?: unknown } = await response.json();
  return {
    status: typeof answer.status === 'string' ? answer.status : 'failed',
    ways: Array.isArray(answer.ways) ? (answer.ways as AdministratorWay[]) : []
  };
}

// An administrator could not be added. The reason says why, and for what is
// not valid, the message in plain words, never quoting what was typed.
export class AdministratorRefused extends Error {
  constructor(readonly reason: string, readonly said: string | null = null) {
    super(`The administrator was not added (${reason})`);
  }
}

async function refused(response: Response): Promise<AdministratorRefused> {
  let answer: { reason?: string; message?: string } = {};
  try {
    answer = await response.json();
  } catch {
    // The reason is not known
  }
  return new AdministratorRefused(answer.reason ?? 'failed', answer.message ?? null);
}

// Opens the web window at a way's sign in, for the person to sign in to their live application
export async function openAdministratorSignIn(way: string): Promise<void> {
  const response = await fetch('/api/release/administrator/sign-in', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ way })
  });
  if (!response.ok) {
    throw await refused(response);
  }
}

// Adds an administrator of the live application, with what the person typed,
// or as who they signed in as in the web window
export async function addAdministrator(way: string, answers: Record<string, string>): Promise<void> {
  const response = await fetch('/api/release/administrator', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ way, answers })
  });
  if (!response.ok) {
    throw await refused(response);
  }
}

export async function fetchRelease(): Promise<Release> {
  const response = await fetch('/api/release');
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
  return response.json();
}

// The release could not be started. Only the reason says why.
export class ReleaseRefused extends Error {
  constructor(readonly reason: string) {
    super(`The release was refused: ${reason}`);
  }
}

// Cancels releasing the change, going back to prototyping. One not releasing
// is taken as cancelled.
// What final review shows of a release ready to go live
export interface Review {
  // What the change does, as the release summed it up
  summary: string | null;
  // Test files the release added or changed
  testsAdded: number;
  // Why no test was needed, when none was, such as 'looks_only'
  noTests: string | null;
  // How much of the change the tests ran, when measured
  coverage: {
    status?: string;
    backEnd?: { lines: number; covered: number };
    frontEnd?: { lines: number; covered: number };
  } | null;
  // Lines final review's fixes change in all, and the most they may
  fixLines: number;
  fixLimit: number;
}

// Whether a newer OfficeAssistant is out, asked once OfficeAssistant itself failed releasing
export async function fetchNewer(): Promise<'newer' | 'current' | 'not_known'> {
  const response = await fetch('/api/release/newer');
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
  return (await response.json()).newer;
}

export async function fetchReview(): Promise<Review> {
  const response = await fetch('/api/release/review');
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
  return response.json();
}

export async function cancelRelease(): Promise<void> {
  const response = await fetch('/api/release', { method: 'DELETE' });
  if (!response.ok && response.status !== 409) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
}

// A change large enough to be warned of before it is released
export interface LargeChange {
  // Lines the change adds and removes
  lines: number;
  // Lines from which a change is large
  warnAt: number;
}

// Another change is being released, from this computer or another, so the
// person is asked whether to release theirs in its place
export interface HeldRelease {
  // The summary of the change being released, once written
  held: string | null;
  // Who started it, and whether that is this person, perhaps on another computer
  person?: string | null;
  you?: boolean;
  // When it was started, as ISO 8601, and the stage it reached
  started?: string | null;
  stage?: string | null;
}

// Starts releasing the change, or carries on a paused release. One already
// releasing is taken as started. A large change is not started, but answers its
// size, so the person is warned first, then started once they want it. Another
// change being released answers that, so the person is asked first whether to
// release theirs in its place.
export async function startRelease(largeWanted = false, takeWanted = false): Promise<LargeChange | HeldRelease | null> {
  const query = [largeWanted ? 'large=wanted' : null, takeWanted ? 'take=wanted' : null].filter(Boolean).join('&');
  const response = await fetch(query ? `/api/release?${query}` : '/api/release', { method: 'POST' });
  if (response.ok) {
    return null;
  }
  let reason = 'failed';
  let answer: {
    reason?: string; lines?: unknown; warnAt?: unknown; summary?: unknown;
    person?: unknown; you?: unknown; started?: unknown; stage?: unknown
  } = {};
  try {
    answer = await response.json();
    reason = answer.reason ?? 'failed';
  } catch {
    // No reason given
  }
  if (reason === 'large_change' && typeof answer.lines === 'number' && typeof answer.warnAt === 'number') {
    return { lines: answer.lines, warnAt: answer.warnAt };
  }
  if (reason === 'release_held') {
    return {
      held: typeof answer.summary === 'string' ? answer.summary : null,
      person: typeof answer.person === 'string' ? answer.person : null,
      you: answer.you === true,
      started: typeof answer.started === 'string' ? answer.started : null,
      stage: typeof answer.stage === 'string' ? answer.stage : null
    };
  }
  if (reason !== 'already_releasing') {
    throw new ReleaseRefused(reason);
  }
  return null;
}

export interface AwsConnection {
  // not_connected, connecting, connected, root when signed in as the account's
  // root user, which only makes the person's administrator, ended once AWS's
  // session ends, or failed
  state: string;
  // Why it failed: cancelled, no_permission or failed
  reason: string | null;
  account: string | null;
  principal: string | null;
  // The administrator made from the root sign in, to connect again as
  administrator: { username: string; account: string | null } | null;
}

// Makes the person's AWS administrator, signed in as the account's root user,
// with what they typed. Answers its fixed status: made, exists, weak_password,
// invalid_name, not_root, not_connected or failed.
export async function makeAwsAdministrator(username: string, password: string): Promise<string> {
  const response = await fetch('/api/aws/administrator', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, password })
  });
  if (!response.ok) {
    return 'failed';
  }
  return ((await response.json()) as { status?: string }).status ?? 'failed';
}

export async function fetchAws(): Promise<AwsConnection> {
  const response = await fetch('/api/aws');
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
  return response.json();
}

export async function connectAws(): Promise<void> {
  const response = await fetch('/api/aws', { method: 'POST' });
  if (!response.ok) {
    throw new Error(`Connecting to AWS could not start (${response.status})`);
  }
}

// A free allowance of the account in use. near once AWS expects it close to its limit
export type Allowance = {
  service: string;
  what?: string;
  unit?: string;
  used: number;
  forecast?: number;
  limit: number;
  near: boolean;
};

// The account's costs: billing_page when only AWS's Billing page shows them,
// read with the figures of its running budget, in US dollars, or no_budget.
// What AWS has not worked out yet is left out
export type AwsCosts = {
  status: 'billing_page' | 'read' | 'no_budget' | 'not_read';
  address?: string;
  // Whether AWS is being asked now
  reading?: boolean;
  // First day of the month the figures are of, in UTC
  month?: string;
  budget?: string;
  spent?: string;
  forecast?: string;
  credits?: string;
  months?: { month: string; spent: string }[];
  allowances?: Allowance[];
  // Whether the AI is being asked about them, and what it said
  advising?: boolean;
  advice?: string;
};

// How setting the running budget ended
export type BudgetAnswer = 'set' | 'not_an_amount' | 'not_an_email' | 'not_connected' | 'billing_page' | 'failed';

export async function setAwsBudget(amount: string, email: string | null): Promise<BudgetAnswer> {
  const response = await fetch('/api/aws/costs/budget', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(email === null ? { amount } : { amount, email })
  });
  if (!response.ok) {
    throw new Error(`The running budget was not set (${response.status})`);
  }
  return ((await response.json()) as { status: BudgetAnswer }).status;
}

export async function askAboutCosts(): Promise<void> {
  const response = await fetch('/api/aws/costs/advice', { method: 'POST' });
  if (!response.ok) {
    throw new Error(`Your AI could not be asked (${response.status})`);
  }
}

export async function fetchAwsCosts(): Promise<AwsCosts> {
  const response = await fetch('/api/aws/costs');
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
  return response.json();
}

export async function openAwsCosts(): Promise<void> {
  const response = await fetch('/api/aws/costs', { method: 'POST' });
  if (!response.ok) {
    throw new Error(`AWS's Billing page could not be opened (${response.status})`);
  }
}

export async function disconnectAws(): Promise<void> {
  const response = await fetch('/api/aws', { method: 'DELETE' });
  if (!response.ok) {
    throw new Error(`AWS could not be disconnected (${response.status})`);
  }
}

// Removing the application from AWS, as the person pressed Remove from AWS
export type RemovalPart = { kind: string; name: string; region?: string };
export type Removal = {
  state: 'idle' | 'listing' | 'listed' | 'nothing' | 'removing' | 'removed' | 'failed' | 'advising';
  application: string | null;
  found: RemovalPart[];
  left: RemovalPart[];
  // Fixed status of a failure: not_connected, stack_not_removed, partly_removed or failed
  failure: string | null;
  // What OfficeAssistant advised, once asked for help
  advice: string | null;
};

// Why a step of removing could not start, by its fixed reason
export class RemovalRefused extends Error {
  constructor(readonly reason: string) {
    super(reason);
  }
}

export async function fetchRemoval(): Promise<Removal> {
  const response = await fetch('/api/aws/removal');
  if (!response.ok) {
    throw new Error(`Removing from AWS could not be read (${response.status})`);
  }
  return response.json();
}

async function removalStep(path: string, method: string, body?: unknown): Promise<void> {
  const response = await fetch(path, {
    method,
    headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  if (!response.ok) {
    const refused: { reason?: string } = await response.json().catch(() => ({}));
    throw new RemovalRefused(refused.reason ?? 'failed');
  }
}

// Lists what would be removed. Nothing is removed
export function listRemoval(): Promise<void> {
  return removalStep('/api/aws/removal', 'POST');
}

// Removes it for good, from AWS and this computer, once the person typed the application's name
export function confirmRemoval(name: string): Promise<void> {
  return removalStep('/api/aws/removal/confirm', 'POST', { name });
}

export function helpRemoval(): Promise<void> {
  return removalStep('/api/aws/removal/help', 'POST');
}

export function closeRemoval(): Promise<void> {
  return removalStep('/api/aws/removal', 'DELETE');
}

// A file the person gave while prototyping, such as a spreadsheet of their prices
export interface ExampleFile {
  name: string;
  kind: string;
  size: number;
}

// The largest file given, matching what the back end accepts
export const MAX_EXAMPLE = 10 * 1024 * 1024;

// The web server accepts only small requests, so a file is sent in parts
const EXAMPLE_PART = 512 * 1024;

// Thrown with the fixed status saying why a file was not given
export class ExampleRefused extends Error {
  constructor(readonly status: string) {
    super(`The file was not given: ${status}`);
  }
}

async function exampleRefused(response: Response): Promise<ExampleRefused> {
  try {
    const status = (await response.json()).status;
    if (typeof status === 'string' && status) {
      return new ExampleRefused(status);
    }
  } catch {
    // Not an answer of ours
  }
  return new ExampleRefused('failed');
}

export async function fetchExamples(): Promise<ExampleFile[]> {
  const response = await fetch('/api/examples');
  if (!response.ok) {
    throw new Error(`Office Assistant did not answer (${response.status})`);
  }
  return (await response.json()).files ?? [];
}

// Sends a file in parts, telling how much is sent, and gives the file as kept
export async function sendExample(file: Blob, name: string, sent: (fraction: number) => void): Promise<ExampleFile> {
  if (file.size > MAX_EXAMPLE) {
    throw new ExampleRefused('too_large');
  }
  let upload: string | null = null;
  let done = 0;
  for (;;) {
    const part = file.slice(done, done + EXAMPLE_PART);
    done += part.size;
    const last = done >= file.size;
    const query = new URLSearchParams({ last: String(last) });
    if (upload) {
      query.set('upload', upload);
    } else {
      query.set('name', name);
    }
    const response: Response = await fetch(`/api/examples?${query}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/octet-stream' },
      body: part
    });
    if (!response.ok) {
      throw await exampleRefused(response);
    }
    const answer = await response.json();
    sent(file.size > 0 ? done / file.size : 1);
    if (last) {
      return answer.file;
    }
    upload = answer.id;
  }
}

export async function removeExample(name: string): Promise<void> {
  const response = await fetch(`/api/examples?${new URLSearchParams({ name })}`, { method: 'DELETE' });
  if (!response.ok && response.status !== 404) {
    throw await exampleRefused(response);
  }
}
