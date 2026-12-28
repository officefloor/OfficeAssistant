import { useEffect, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  answerAiQuestion,
  createAiSession,
  deleteAiSession,
  fetchAiEvents,
  fetchApplication,
  fetchRelease,
  fetchReview,
  fetchNewer,
  cancelRelease,
  fetchVoiceText,
  openAiConversation,
  openWeb,
  fetchTests,
  TestRun,
  showApplication,
  sendAiMessage,
  sendExample,
  sendExamplesMessage,
  fetchExamples,
  removeExample,
  ExampleRefused,
  sendVoice,
  startRelease,
  AiRefused,
  ReleaseRefused,
  type HeldRelease,
  type Release,
  type LargeChange,
  type Review,
  VoiceProblem,
  type AiEvent,
  type Change,
  fetchAwsCosts,
  fetchLive,
  askAdvice,
  AdviceRefused,
} from './api';
import { Messages } from './Messages';
import { BudgetChoice } from './Costs';
import { Administrators, ConnectAws, DomainChoice, GoingLive, ServicesSetUp } from './GoingLive';
import {
  answerFailure,
  applicationFailure,
  messageFailure,
  releaseFailure,
  releasePaused,
  carryOnWords,
  showsAwsSetup,
  AWS_SETUP_VIDEO,
  releaseCancelled,
  cancelWarning,
  RELEASE_LIVE,
  FINAL_REVIEW,
  FIX_CHECKED,
  releaseRefused,
  noTestsReason,
  turnFailure,
  attemptWords,
  againWords,
  isOwnCheck,
  OWN_CHECK,
  partsFilled,
  releaseFilled,
  partsMade,
  deployingWords,
  liveLink,
  exampleFailure,
  fileSize,
  gaveWords,
  withFiles,
  heldWords,
  canRelease as releaseAllowed,
  faultWords,
  releaseWaiting
} from './failures';
import { hush, isReadingAloud, isSpeaking, say, useHoldingSpeech, type Follow } from './speech';
import { canRecord, startRecording, type Recording } from './voice';

// Longest the person can speak in one go, matching what the back end accepts
const MAX_SPEAKING_SECONDS = 115;

// Checks missed in a row, a second or more apart, before the person is told, as one alone soon passes
const MISSED_BEFORE_TOLD = 3;

const VOICE_FAILED = 'Your words could not be turned into text. Try again, or type what you need.';

function microphoneProblem(problem: unknown): string {
  const name = problem instanceof DOMException ? problem.name : '';
  if (name === 'NotAllowedError' || name === 'SecurityError') {
    return 'Your browser is not allowing the microphone. Allow it for this page, then press Speak again.';
  }
  if (name === 'NotFoundError' || name === 'OverconstrainedError') {
    return 'No microphone was found. Plug one in, then press Speak again.';
  }
  return 'Your microphone could not be used. Check it works, then press Speak again.';
}

// What the AI is doing, by the OfficeBuild tool it started, so a long wait
// says what is happening
const TOOLS_WORKING: Record<string, string> = {
  build: 'Building your application. This can take a few minutes…',
  check: 'Checking your application. This can take a few minutes…',
  usage: 'Looking at what you tried…'
};

function toolWorking(name: unknown): string {
  return (typeof name === 'string' && Object.hasOwn(TOOLS_WORKING, name))
    ? TOOLS_WORKING[name]
    : 'Working on your application…';
}

// The marks on the big buttons, drawn here, so nothing is added for them
function MicrophoneMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
      <rect x="9" y="2" width="6" height="12" rx="3" />
      <path d="M5 11a7 7 0 0 0 14 0M12 18v4M8 22h8" />
    </svg>
  );
}

function SendMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinejoin="round">
      <path d="M3 11.5 21 3l-8.5 18-2-7.5z" />
      <path d="M10.5 13.5 21 3" />
    </svg>
  );
}

function ApplicationMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinejoin="round">
      <rect x="3" y="4" width="18" height="16" rx="2" />
      <path d="M3 9h18" />
    </svg>
  );
}

function WebMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
      <circle cx="12" cy="12" r="9" />
      <path d="M3 12h18M12 3c2.5 2.5 3.8 5.5 3.8 9s-1.3 6.5-3.8 9c-2.5-2.5-3.8-5.5-3.8-9S9.5 5.5 12 3z" />
    </svg>
  );
}

function FileMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinejoin="round">
      <path d="M6 3h8l4 4v14H6z" />
      <path d="M14 3v4h4M12 11v6M9 14l3-3 3 3" />
    </svg>
  );
}

function ReleaseMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round">
      <path d="M4 12.5 9.5 18 20 6" />
    </svg>
  );
}

function CancelMark() {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
      <path d="M6 6l12 12M18 6 6 18" />
    </svg>
  );
}

// Each stage of the release, in order, with what it does, so the wait says
// what is happening and why
const RELEASE_STAGES: Record<string, { step: number; name: string; short: string; doing: string }> = {
  tests: {
    step: 1,
    name: 'Writing tests',
    short: 'Tests',
    doing: 'Your AI writes tests from what you asked for and what you tried, so your application keeps working as it grows.'
  },
  clean_code: {
    step: 2,
    name: 'Making your change again, cleanly',
    short: 'Made cleanly',
    doing: 'Your AI makes your change again from what you tried, cleanly, so it stays easy to change.'
  },
  security: {
    step: 3,
    name: 'Checking your change is safe from attack',
    short: 'Safe from attack',
    doing: 'Your AI tries to break in to your application, and fixes what it finds.'
  },
  going_live: {
    step: 4,
    name: 'Going live',
    short: 'Live',
    doing: 'Your application is put on AWS, for everyone to use.'
  }
};
const RELEASE_ORDER = ['tests', 'clean_code', 'security', 'going_live'];

// How much of the change's code its tests ran, in words, when measured
function coverageWords(coverage: Review['coverage']): string {
  if (coverage?.status !== 'measured') {
    return '';
  }
  const lines = (coverage.backEnd?.lines ?? 0) + (coverage.frontEnd?.lines ?? 0);
  const covered = (coverage.backEnd?.covered ?? 0) + (coverage.frontEnd?.covered ?? 0);
  return lines > 0 ? ` The tests run ${Math.round((100 * covered) / lines)}% of the changed code.` : '';
}

// Checking a fix in final review, which is not a step of the release
const REVIEW_DOING = 'Checking your fix before it can go live…';

// What is being done in a try of the release, so each step shows it is moving
// on: the tool the AI started, or OfficeAssistant's own checking
const RELEASE_DOING: Record<string, string> = {
  build: 'Building your application…',
  check: 'Running the tests and checks on your application. This can take a few minutes…',
  run: 'Starting your application…',
  request: 'Trying to break in to your application…',
  checking: 'Checking what was done. This can take a few minutes…',
  checking_again: 'A test did not pass, so checking once more, in case it was only a hiccup…',
  starting: 'Starting your application, to check it is safe from attack…',
  checking_account: 'Checking your AWS account is ready for your application…',
  checking_domain: 'Checking where your application is found on the internet…',
  checking_secrets: 'Checking the services your application uses outside AWS are set up…',
  reading_live: 'Reading what is live in your AWS account, so nothing already there is changed…',
  deploying: 'Putting your application on AWS. The first time this can take ten minutes or more…',
  deploy_application: 'Setting up your application on AWS. The first time this can take 20 minutes, as AWS puts it near people all around the world…',
  keeping_code: 'Keeping your code safe in your AWS account, which starts putting it live…',
  setting_up: 'Getting the release pipeline in your AWS account ready. The first time this can take a few minutes…',
  investigating: 'The release pipeline could not be set up, so your AI is looking into why in your AWS account, without changing anything…',
  guiding: 'Your AI is getting ready to show you what to do in AWS…',
  looking_into: 'That try did not work, so your AI is looking into why in your AWS account, without changing anything…',
  deploy_starting: 'Waiting for AWS to start putting your application live…',
  deploy_version: 'AWS is checking it has what it needs to put your application live…'
};

function releaseDoing(doing: unknown): string {
  if (typeof doing === 'string' && Object.hasOwn(RELEASE_DOING, doing)) {
    return RELEASE_DOING[doing];
  }
  if (typeof doing === 'string' && doing.startsWith('window.')) {
    return 'Looking at your application in its window…';
  }
  return 'Your AI is working on it…';
}

function clock(seconds: number): string {
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
}

// What was said, shown as a conversation. The AI's answers, its failures and
// the questions it asked are on the left, and what the person said on the right.
export interface Entry {
  key: string;
  // A notice is OfficeAssistant's own, never the AI's.
  kind: 'answer' | 'error' | 'asked' | 'person' | 'tests' | 'notice';
  text: string;
  // A run of the tests, kept as it last was, so it stays where it ran
  tests?: TestRun;
  // A notice that Office Assistant runs the tests itself
  own?: boolean;
}

const ENTRY_CLASS: Record<Entry['kind'], string> = {
  answer: 'bubble ai-answer',
  error: 'bubble ai-error',
  asked: 'bubble ai-asked',
  person: 'bubble person-said',
  tests: 'test-run',
  notice: 'release-notice',
};

// One line in the conversation for a run of the tests: a bar for the tests
// whose total is known, and a count going up for those whose total is not.
// What part of the app each tests is never said, as the person need not know.
function TestRunLine({ tests }: { tests: TestRun }) {
  const before = tests.kind === 'before';
  const running = tests.state === 'running';
  // Against the app as it was, tests failing is good: it shows they check the change
  const title = before
    ? (running ? 'Making sure the tests notice your change'
      : tests.state === 'passed' ? 'The tests did not notice your change, so they need writing again'
        : 'The tests notice your change')
    : running ? 'Running the tests of your change'
      : tests.state === 'passed' ? 'The tests of your change passed' : 'The tests of your change did not all pass';
  const failing = before ? 'test-count' : 'test-count test-failing';
  const failingWords = before ? 'failing, as they should' : 'failing';
  const known = tests.known;
  const knownDone = known ? known.passed + known.failed + known.skipped : 0;
  const counted = tests.counted ?? { passed: 0, failed: 0 };
  const hasCounted = counted.passed + counted.failed > 0;
  return (
    <>
      <span className="test-title">{title}</span>
      {before && (
        <span className="test-explain">
          The tests are run on your app as it was before this change. Here a test should fail, as that shows they check
          what you asked for. One failing is enough, so they stop there.
        </span>
      )}
      {known && (
        <span className="test-part">
          <span
            className="test-bar"
            role="progressbar"
            aria-label="Tests run"
            aria-valuemin={0}
            aria-valuemax={known.total}
            aria-valuenow={knownDone}
          >
            <span className="test-bar-fill" style={{ width: `${known.total > 0 ? (100 * knownDone) / known.total : 0}%` }} />
          </span>
          {knownDone} of {known.total} tests
          {known.failed > 0 && <>, <span className={failing}>{known.failed} {failingWords}</span></>}
        </span>
      )}
      {hasCounted && (
        <span className="test-part">
          {known ? 'Other tests' : 'Tests'}: {counted.passed} passed
          {counted.failed > 0 && <>, <span className={failing}>{counted.failed} {failingWords}</span></>}
        </span>
      )}
      {running && !known && !hasCounted && (
        <span className="test-part">Building your app and starting it for the tests…</span>
      )}
    </>
  );
}

interface Question {
  id: string;
  text: string;
  options: string[];
}

interface WorkspaceProps {
  // The stage of the change, from Git, or null when not known
  stage: Change['stage'] | null;
  // The requirements are taken with nothing yet built, so the AI is asked to build them
  firstBuild?: boolean;
  // main moved on in a way that could not be joined with the change by itself, so the AI joins them
  joining?: boolean;
  // What the person asked for after a release, to send once this conversation starts
  carried: string | null;
  onCarried: () => void;
  // What was shown before a new conversation started in the same project, so
  // the page reads as one conversation
  earlier: Entry[];
  onEntries: (entries: Entry[]) => void;
  // Starts a change after a release, carrying what the person asked for into
  // its conversation. Throws with the words to show when it can not.
  onStartChange: (text: string) => Promise<void>;
}

export function Workspace({ stage, firstBuild, joining, carried, onCarried, earlier, onEntries, onStartChange }: WorkspaceProps) {
  const queryClient = useQueryClient();
  const [sessionId, setSessionId] = useState<string | null>(null);
  const [entries, setEntries] = useState<Entry[]>(earlier);
  const [question, setQuestion] = useState<Question | null>(null);
  const [prompt, setPrompt] = useState('');
  const [waiting, setWaiting] = useState(false);
  // What the AI is doing while it runs one of OfficeBuild's tools, or null
  const [working, setWorking] = useState<string | null>(null);
  const [turn, setTurn] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  // Release was pressed before signing in to AWS, so its sign in is shown, with
  // Release greyed, until the person continues
  const [releaseNeedsAws, setReleaseNeedsAws] = useState(false);
  const [voice, setVoice] = useState<'idle' | 'starting' | 'listening' | 'working'>('idle');
  const [spoken, setSpoken] = useState(0);
  const recording = useRef<Recording | null>(null);
  const mounted = useRef(true);
  const focusPrompt = useRef(false);
  const input = useRef<HTMLTextAreaElement>(null);
  const lastEventId = useRef(0);
  const turnHadMessage = useRef(false);
  const created = useRef<string | null>(null);
  const nextKey = useRef(earlier.length + 1);
  const end = useRef<HTMLDivElement>(null);
  // What is shown, by entry, so reading aloud can follow it down the page
  const shownEntries = useRef(new Map<string, HTMLElement>());
  const questionBox = useRef<HTMLDivElement>(null);
  // Whether the page follows the reading, until the person scrolls themselves
  const following = useRef(true);
  // The prompt of the turn, put aside while the box takes an answer to a question
  // What the person last sent, put back in the box if it could not be done
  const sent = useRef('');

  // Follows the reading of what is shown down the page, then shows the box to
  // answer in once nothing else is to be read
  const followReading = (shown: () => HTMLElement | null | undefined): Follow => ({
    progress: (part) => {
      const element = shown();
      if (!following.current || !element) {
        return;
      }
      const box = element.getBoundingClientRect();
      // The words being read sit a little above the middle of the window
      const top = window.scrollY + box.top + box.height * part - window.innerHeight * 0.4;
      if (top > window.scrollY + 8) {
        window.scrollTo({ top, behavior: 'smooth' });
      }
    },
    end: (last) => {
      if (last && following.current) {
        end.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
      }
    }
  });

  // The application, started for the person to try once the AI has answered
  const application = useQuery({
    queryKey: ['application'],
    queryFn: fetchApplication,
    refetchInterval: 1000
  }).data;

  const [openingWeb, setOpeningWeb] = useState(false);
  // Whether OfficeAssistant has stopped answering, until it answers again
  const [notAnswering, setNotAnswering] = useState(false);

  // The application's tests, shown in the conversation where they run
  const tests = useQuery({
    queryKey: ['tests'],
    queryFn: fetchTests,
    refetchInterval: 1000,
    enabled: stage === 'prototyping' || stage === 'releasing'
  }).data;
  // A run that ended before the page opened is not added again
  const testsFirstSeen = useRef(true);
  useEffect(() => {
    if (!tests) {
      return;
    }
    const isFirst = testsFirstSeen.current;
    testsFirstSeen.current = false;
    if (!tests.run) {
      return;
    }
    setEntries((current) => {
      const at = current.findIndex((entry) => entry.kind === 'tests' && entry.tests?.run === tests.run);
      if (at >= 0) {
        if (JSON.stringify(current[at].tests) === JSON.stringify(tests)) {
          return current;
        }
        const updated = [...current];
        updated[at] = { ...current[at], tests };
        return updated;
      }
      if (isFirst && tests.state !== 'running') {
        return current;
      }
      return [...current, { key: String(nextKey.current++), kind: 'tests', text: '', tests }];
    });
  }, [tests]);
  const [showingApplication, setShowingApplication] = useState(false);

  // The files the person gave while prototyping, such as a spreadsheet of their
  // prices, kept only on this computer
  const examples = useQuery({
    queryKey: ['examples'],
    queryFn: fetchExamples,
    refetchInterval: 5000,
    enabled: stage === 'prototyping' || stage === 'released'
  }).data;
  // Each file being given, with how much is sent
  const [giving, setGiving] = useState<{ name: string; sent: number }[]>([]);
  // Files given once live, told to the AI with the next change's first request
  const [givenNext, setGivenNext] = useState<string[]>([]);
  const [dragging, setDragging] = useState(false);
  const filePicker = useRef<HTMLInputElement>(null);

  // The release run, which runs in OfficeAssistant, so carries on whatever the
  // page does. Still asked once released, as going live merges before it pushes,
  // so the page sees the run end
  const release = useQuery({
    queryKey: ['release'],
    queryFn: fetchRelease,
    refetchInterval: 1000,
    enabled: stage === 'prototyping' || stage === 'releasing' || stage === 'released'
  }).data;
  const [pressingRelease, setPressingRelease] = useState(false);
  // OfficeAssistant itself went wrong, so whether a newer one is out to mend it
  const faulted = release?.outcome === 'paused' && release.status === 'officeassistant_fault';
  const newer = useQuery({
    queryKey: ['newer'],
    queryFn: fetchNewer,
    refetchInterval: 30000,
    enabled: faulted
  }).data;
  // Where the application is live, and whether its first administrator is still to be added
  const live = useQuery({ queryKey: ['live'], queryFn: fetchLive, refetchInterval: 10000 }).data;
  // Where the account's costs are, said once the change is live
  const costs = useQuery({ queryKey: ['awsCosts'], queryFn: fetchAwsCosts, refetchInterval: 10000 }).data;
  // The run seen running, so its end is shown once, and not again on reloading
  const releaseSeen = useRef(0);
  const releaseOpened = useRef(false);
  // The stage the run was seen in, so its end says what to do next
  const releaseSeenStage = useRef<string | null>(null);
  // Under way: running, paused for the person, or going back as cancelled
  const releaseUnderWay = release?.outcome === 'running' || release?.outcome === 'paused' || release?.outcome === 'cancelling';
  const releasing = stage === 'releasing' || releaseUnderWay || pressingRelease;
  // Ready to go live: the person tries it a last time, asks for fixes, or goes live
  const finalReview = stage === 'releasing' && release?.outcome === 'ready' && release.stage === 'review' && !pressingRelease;
  // Going live, so the box asks the AI for advice, and Cancel release is beside it
  const goingLive = stage === 'releasing' && release?.stage === 'going_live'
    && (release.outcome === 'running' || release.outcome === 'paused' || release.outcome === 'needs_aws');
  const [asking, setAsking] = useState(false);
  const review = useQuery({
    queryKey: ['review', release?.run],
    queryFn: fetchReview,
    enabled: finalReview
  }).data;
  // Cancelling asks first, as the release then starts again from the beginning
  const [confirmingCancel, setConfirmingCancel] = useState(false);
  // A large change is warned of before its release starts
  const [largeChange, setLargeChange] = useState<LargeChange | null>(null);
  // Another change is being released, so the person is asked whether to release theirs in its place
  const [heldRelease, setHeldRelease] = useState<HeldRelease | null>(null);
  // The person chose to release theirs in its place, kept should a large change then be warned of
  const [takeWanted, setTakeWanted] = useState(false);
  // A prompt changes the change, so it is measured again when Release is next pressed
  useEffect(() => {
    if (turn) {
      setLargeChange(null);
      setHeldRelease(null);
      setTakeWanted(false);
    }
  }, [turn]);

  // What the AI says while releasing, shown in the conversation as it is said,
  // and read aloud as any answer is
  const releaseSaid = useRef<{ run: number; shown: number } | null>(null);
  useEffect(() => {
    if (!release || release.run === 0) {
      return;
    }
    const said = release.said ?? [];
    const known = releaseSaid.current;
    const underWay = release.outcome === 'running' || release.outcome === 'paused' || release.outcome === 'needs_aws'
      || release.outcome === 'cancelling';
    // As the page opens, a run under way shows what was said without reading
    // it again, while an ended run's words were shown before
    const isOpening = known === null;
    const from = isOpening ? (underWay ? 0 : said.length) : known.run === release.run ? known.shown : 0;
    releaseSaid.current = { run: release.run, shown: Math.max(from, said.length) };
    const shown: Entry[] = said.slice(from).map((text) => ({ key: String(nextKey.current++), kind: 'answer', text }));
    if (shown.length === 0) {
      return;
    }
    setEntries((current) => [...current, ...shown]);
    if (!isOpening && isReadingAloud()) {
      following.current = true;
      for (const entry of shown) {
        say(entry.text, followReading(() => shownEntries.current.get(entry.key)));
      }
    }
  }, [release?.run, release?.said?.length]);

  // Why a stage or its tests are done again, said once, before the run it is of
  const againSaid = useRef(new Set<string>());
  const again = release?.outcome === 'running' ? againWords(release.stage, release.doing, release.status, release.attempt) : null;
  // Office Assistant's own run of the tests, after the AI's, said once a try
  const testsBefore = useRef<string | null>(null);
  // Only a run that ended, as its own may be seen before the release says so
  if (release?.doing !== 'checking' && tests?.run && tests.state !== 'running') {
    testsBefore.current = tests.run;
  }
  const ownCheckKey = release?.outcome === 'running' && isOwnCheck(release.doing, tests, testsBefore.current)
    ? `${release.run} ${release.stage} ${release.attempt} own check` : null;
  const againKey = again && release ? `${release.run} ${release.stage} ${release.attempt} ${again}` : null;
  const sayNotice = (key: string, text: string, own = false) => {
    if (againSaid.current.has(key)) {
      return;
    }
    againSaid.current.add(key);
    const notice: Entry = { key: String(nextKey.current++), kind: 'notice', text, own };
    setEntries((current) => {
      // The run may have been seen starting first
      const last = current[current.length - 1];
      return last?.kind === 'tests' && last.tests?.state === 'running'
        ? [...current.slice(0, -1), notice, last]
        : [...current, notice];
    });
    if (isReadingAloud()) {
      following.current = true;
      say(text, followReading(() => shownEntries.current.get(notice.key)));
    }
  };
  useEffect(() => {
    if (again && againKey) {
      sayNotice(againKey, again);
    }
  }, [againKey]);
  useEffect(() => {
    if (ownCheckKey) {
      sayNotice(ownCheckKey, OWN_CHECK, true);
    }
  }, [ownCheckKey]);

  useEffect(() => {
    if (!release) {
      return;
    }
    // As the page opens after a release went back, why is said again, without
    // reading it aloud, until the next release starts
    const isOpening = !releaseOpened.current;
    releaseOpened.current = true;
    if (isOpening && release.run !== 0 && release.outcome === 'went_back' && stage === 'prototyping') {
      showWentBack(release, false);
      return;
    }
    if (release.outcome === 'running' || release.outcome === 'paused' || release.outcome === 'needs_aws'
      || release.outcome === 'cancelling') {
      releaseSeen.current = release.run;
      releaseSeenStage.current = release.stage;
      return;
    }
    if (release.run === 0 || release.run !== releaseSeen.current) {
      return;
    }
    // Ended, so the change moves on, or back to prototyping
    releaseSeen.current = -1;
    setConfirmingCancel(false);
    void queryClient.invalidateQueries({ queryKey: ['projects'] });
    if (release.outcome === 'went_back' || release.outcome === 'cancelled') {
      renewSession();
    }
    if (release.outcome === 'cancelled') {
      setEntries((current) => [...current, { key: String(nextKey.current++), kind: 'error', text: releaseCancelled(release.stage) }]);
    }
    // What to do next, said as any answer is, as the person must act
    if (release.outcome === 'live') {
      // Where it is live is read again for the live panel, with its link
      void queryClient.invalidateQueries({ queryKey: ['live'] });
      const text = RELEASE_LIVE;
      const key = String(nextKey.current++);
      setEntries((current) => [...current, { key, kind: 'answer', text }]);
      if (isReadingAloud()) {
        following.current = true;
        say(text, followReading(() => shownEntries.current.get(key)));
      }
    }
    const next = release.outcome === 'ready' && release.stage === 'review'
        ? releaseSeenStage.current === 'review' ? FIX_CHECKED : FINAL_REVIEW
        : null;
    if (next) {
      const key = String(nextKey.current++);
      setEntries((current) => [...current, { key, kind: 'answer', text: next }]);
      if (isReadingAloud()) {
        following.current = true;
        say(next, followReading(() => shownEntries.current.get(key)));
      }
    }
    if (release.outcome === 'went_back') {
      showWentBack(release, true);
    }
  }, [release?.run, release?.outcome]);

  // Why the release went back, then what the AI said of it, unless already in the conversation
  const showWentBack = (release: Release, isRead: boolean) => {
    const shown: Entry[] = [{ key: String(nextKey.current++), kind: 'error', text: releaseFailure(release.stage, release.status) }];
    if (release.message && !(release.said ?? []).includes(release.message.trim())) {
      shown.push({ key: String(nextKey.current++), kind: 'answer', text: release.message });
    }
    setEntries((current) => [...current, ...shown]);
    if (isRead && isReadingAloud()) {
      following.current = true;
      const last = shown[shown.length - 1].key;
      say(shown.map((entry) => entry.text).join(' '), followReading(() => shownEntries.current.get(last)));
    }
  };

  // Back to prototyping, OfficeBuild's tools were started again to build
  // without tests, so the conversation carries on in a new session that uses
  // them, still showing all that was said
  const renewSession = () => {
    const old = created.current;
    created.current = null;
    setSessionId(null);
    if (old) {
      void deleteAiSession(old);
    }
    createAiSession()
      .then((id) => {
        if (!mounted.current) {
          void deleteAiSession(id);
          return;
        }
        created.current = id;
        lastEventId.current = 0;
        setSessionId(id);
      })
      .catch(() => {
        if (mounted.current) {
          setProblem('Office Assistant could not start. Try closing and opening it again.');
        }
      });
  };

  const pressRelease = async (largeWanted = false, take = takeWanted) => {
    hush();
    setProblem(null);
    setReleaseNeedsAws(false);
    setLargeChange(null);
    setHeldRelease(null);
    setTakeWanted(take);
    setPressingRelease(true);
    try {
      const asked = await startRelease(largeWanted, take);
      if (asked) {
        if (mounted.current) {
          if ('held' in asked) {
            setHeldRelease(asked);
          } else {
            setLargeChange(asked);
          }
        }
        return;
      }
      setTakeWanted(false);
      await queryClient.invalidateQueries({ queryKey: ['release'] });
      await queryClient.invalidateQueries({ queryKey: ['projects'] });
    } catch (failure) {
      const reason = failure instanceof ReleaseRefused ? failure.reason : 'failed';
      if (reason === 'not_connected') {
        setReleaseNeedsAws(true);
      } else {
        setProblem(releaseRefused(reason));
      }
    } finally {
      if (mounted.current) {
        setPressingRelease(false);
      }
    }
  };

  const pressCancel = async () => {
    hush();
    setProblem(null);
    setConfirmingCancel(false);
    try {
      await cancelRelease();
      await queryClient.invalidateQueries({ queryKey: ['release'] });
    } catch {
      setProblem('The release could not be cancelled. Try again.');
    }
  };

  useEffect(() => {
    let cancelled = false;
    createAiSession()
      .then((id) => {
        if (cancelled) {
          void deleteAiSession(id);
          return;
        }
        created.current = id;
        setSessionId(id);
      })
      .catch(() => {
        if (!cancelled) {
          setProblem('Office Assistant could not start. Try closing and opening it again.');
        }
      });
    // Closing or reloading the page does not remove it, so the session is
    // ended as the page goes. Each session holds the AI's own program.
    const leaving = () => {
      const id = created.current;
      created.current = null;
      if (id) {
        void deleteAiSession(id);
      }
    };
    // A page the browser kept aside, and shows again, has no session, so starts again
    const returning = (event: PageTransitionEvent) => {
      if (event.persisted) {
        window.location.reload();
      }
    };
    window.addEventListener('pagehide', leaving);
    window.addEventListener('pageshow', returning);
    return () => {
      cancelled = true;
      window.removeEventListener('pagehide', leaving);
      window.removeEventListener('pageshow', returning);
      leaving();
    };
  }, []);

  useEffect(() => {
    if (!sessionId) {
      return;
    }
    let stopped = false;

    const add = (kind: Entry['kind'], text: string) => {
      const key = String(nextKey.current++);
      setEntries((current) => [...current, { key, kind, text }]);
      if (isReadingAloud()) {
        following.current = true;
        say(text, followReading(() => shownEntries.current.get(key)));
      }
    };

    const handle = (event: AiEvent) => {
      const data = event.data ?? {};
      if (event.name === 'message') {
        if (data.text) {
          turnHadMessage.current = true;
          add('answer', data.text);
          // What it says next follows the tool, so it is no longer doing that
          setWorking(null);
        }
      } else if (event.name === 'tool') {
        setWorking(toolWorking(data.name));
      } else if (event.name === 'done') {
        if (!turnHadMessage.current && data.text) {
          add('answer', data.text);
        }
        // The turn may have written the requirements, which moves the change on
        void queryClient.invalidateQueries({ queryKey: ['projects'] });
        turnHadMessage.current = false;
        setWaiting(false);
        setQuestion(null);
        // It has answered, so the box is ready for the next prompt
        setPrompt('');
        setTurn(false);
      } else if (event.name === 'error') {
        add('error', turnFailure(data.reason));
        turnHadMessage.current = false;
        setWaiting(false);
        setQuestion(null);
        // What was sent goes back in the box, so the person can send it again
        setPrompt((current) => current || sent.current);
        setTurn(false);
      } else if (event.name === 'question') {
        const asked = data.text ?? 'Office Assistant needs an answer.';
        setQuestion({ id: String(data.id ?? ''), text: asked, options: data.options ?? ['OK'] });
        if (isReadingAloud()) {
          following.current = true;
          say(asked, followReading(() => questionBox.current));
        }
        setWaiting(false);
      }
    };

    // One request at a time, as two at once would both take the same events
    let asking = false;
    let missed = 0;
    const poll = async () => {
      if (asking) {
        return;
      }
      asking = true;
      try {
        const answer = await fetchAiEvents(sessionId, lastEventId.current);
        if (stopped) {
          return;
        }
        missed = 0;
        setNotAnswering(false);
        lastEventId.current = answer.last;
        for (const event of answer.events) {
          handle(event);
        }
        if (answer.lost) {
          setProblem('Your session ended. Refresh the page to start again.');
        }
      } catch {
        if (!stopped) {
          // Nothing is lost, as the next asks for all since the last answered
          missed++;
          setNotAnswering(missed >= MISSED_BEFORE_TOLD);
        }
      } finally {
        asking = false;
      }
    };

    void poll();
    const timer = window.setInterval(poll, 1000);
    return () => {
      stopped = true;
      setNotAnswering(false);
      window.clearInterval(timer);
    };
  }, [sessionId]);

  // What the person asked for after a release, now its change has started.
  // Otherwise, while the questions are worked through, the AI asks the first
  // one, so the person never has to start them, and once they are, the AI
  // builds what they ask for.
  useEffect(() => {
    if (sessionId && carried) {
      // Already shown as said, in the conversation before the change started
      onCarried();
      void submit(carried, true);
    } else if (sessionId && !joining && (stage === 'new' || stage === 'gathering' || firstBuild)) {
      void openConversation();
    }
  }, [sessionId]);

  // Back to prototyping as main could not be joined by itself, so the AI joins
  // them, then says what changed for the person to try
  useEffect(() => {
    if (sessionId && joining) {
      void openConversation();
    }
  }, [sessionId, joining]);

  useEffect(() => {
    onEntries(entries);
  }, [entries]);

  // A wait that ends, by an answer, a question or a failure, ends what the AI was doing
  useEffect(() => {
    if (!waiting) {
      setWorking(null);
    }
  }, [waiting]);

  // Shows what is new, down to the box to answer in. While it is read aloud,
  // the page follows the reading instead.
  useEffect(() => {
    if (!(isReadingAloud() && isSpeaking())) {
      end.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
    }
  }, [entries.length, question, application?.state, release?.outcome]);

  // The person scrolling themselves stops the page following the reading
  useEffect(() => {
    const stop = () => {
      following.current = false;
    };
    window.addEventListener('wheel', stop, { passive: true });
    window.addEventListener('touchmove', stop, { passive: true });
    return () => {
      window.removeEventListener('wheel', stop);
      window.removeEventListener('touchmove', stop);
    };
  }, []);

  // Let go of the microphone when the page is left
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      hush();
      recording.current?.cancel();
      recording.current = null;
    };
  }, []);


  const speak = async () => {
    if (voice !== 'idle') {
      return;
    }
    // Stop talking, so the microphone hears only the person
    hush();
    setProblem(null);
    setSpoken(0);
    setVoice('starting');
    try {
      const started = await startRecording();
      if (!mounted.current) {
        started.cancel();
        return;
      }
      recording.current = started;
      setVoice('listening');
    } catch (failure) {
      if (mounted.current) {
        setVoice('idle');
        setProblem(microphoneProblem(failure));
      }
    }
  };

  // Throws away what was said, sending nothing, so the person can start again
  const cancelSpeaking = () => {
    recording.current?.cancel();
    recording.current = null;
    setSpoken(0);
    setVoice('idle');
  };

  const stopSpeaking = async () => {
    const current = recording.current;
    if (!current) {
      return;
    }
    recording.current = null;
    setVoice('working');
    let text = '';
    try {
      const samples = await current.stop();
      const id = await sendVoice(samples, navigator.language ?? '');
      for (;;) {
        const answer = await fetchVoiceText(id);
        if (!mounted.current) {
          return;
        }
        if (answer.state === 'done') {
          text = (answer.text ?? '').trim();
          break;
        }
        if (answer.state === 'failed') {
          throw new VoiceProblem(answer.message ?? VOICE_FAILED);
        }
        await new Promise((resolve) => window.setTimeout(resolve, 500));
      }
    } catch (failure) {
      if (mounted.current) {
        setProblem(failure instanceof VoiceProblem ? failure.message : VOICE_FAILED);
      }
    }
    if (mounted.current) {
      setVoice('idle');
      if (text) {
        // Show the person their words, and send them
        setPrompt(text);
        await submit(text);
      }
    }
  };

  // Once the AI has answered, put the person back in the box for the next
  // prompt. The page is left where it is, so reading aloud can follow the
  // answer down to the box, rather than jumping past it.
  useEffect(() => {
    if (turn) {
      focusPrompt.current = true;
    } else if (focusPrompt.current) {
      focusPrompt.current = false;
      input.current?.focus({ preventScroll: true });
    }
  }, [turn]);

  // Count the seconds while listening, and stop before it is too long to send
  useEffect(() => {
    if (voice !== 'listening') {
      return;
    }
    const timer = window.setInterval(() => setSpoken((seconds) => seconds + 1), 1000);
    return () => window.clearInterval(timer);
  }, [voice]);

  useEffect(() => {
    if (voice === 'listening' && spoken >= MAX_SPEAKING_SECONDS) {
      void stopSpeaking();
    }
  }, [voice, spoken]);

  // Shows what the person said, on their side of the conversation
  const showSaid = (text: string) => {
    const key = String(nextKey.current++);
    setEntries((current) => [...current, { key, kind: 'person', text }]);
    following.current = true;
  };

  // Asks the AI for advice while going live, shown as said, its answer coming
  // with what the release says
  const advise = async (text: string) => {
    showSaid(text);
    setPrompt('');
    hush();
    setProblem(null);
    setAsking(true);
    try {
      await askAdvice(text);
      await queryClient.invalidateQueries({ queryKey: ['release'] });
    } catch (failure) {
      setPrompt(text);
      setProblem(failure instanceof AdviceRefused && failure.reason === 'advising'
        ? 'Your AI is still answering. Ask again once it has.'
        : 'Your AI could not be asked just now. Try again.');
    } finally {
      if (mounted.current) {
        setAsking(false);
      }
    }
  };

  // Sends the prompt, shown as said, emptying the box as a message does. While
  // the AI waits on a question, it is the person's own answer to it.
  const submit = async (written: string, shown = false) => {
    // Files given for the next change are said with its first request
    const text = stage === 'released' && written ? withFiles(written, givenNext) : written;
    if (goingLive && !question) {
      if (text) {
        await advise(text);
      }
      return;
    }
    if (question && text) {
      await answer(text);
      return;
    }
    if (!sessionId || !text || turn) {
      return;
    }
    if (!shown) {
      showSaid(text);
    }
    sent.current = text;
    setPrompt('');
    hush();
    setProblem(null);
    turnHadMessage.current = false;
    setTurn(true);
    setWaiting(true);
    if (stage === 'released') {
      // A new change, whose questions start a new conversation, which sends this
      try {
        await onStartChange(text);
      } catch (failure) {
        if (mounted.current) {
          setWaiting(false);
          setTurn(false);
          setPrompt(written);
          setProblem(failure instanceof Error ? failure.message : 'Your change could not be started. Try again.');
        }
      }
      return;
    }
    try {
      await sendAiMessage(sessionId, text);
    } catch (failure) {
      setWaiting(false);
      setTurn(false);
      setPrompt(text);
      setProblem(messageFailure(failure instanceof AiRefused ? failure.status : 0));
    }
  };

  // Opens the conversation, showing it is working until the first question comes
  const openConversation = async () => {
    if (!sessionId || turn) {
      return;
    }
    turnHadMessage.current = false;
    setTurn(true);
    setWaiting(true);
    try {
      await openAiConversation(sessionId);
    } catch (failure) {
      setWaiting(false);
      setTurn(false);
      setProblem(messageFailure(failure instanceof AiRefused ? failure.status : 0));
    }
  };

  const send = async () => {
    if (voice === 'idle') {
      await submit(prompt.trim());
    }
  };

  // Gives files to OfficeAssistant, then asks it to look at them, as a prompt
  // of the change
  const giveFiles = async (files: File[]) => {
    if (files.length === 0) {
      return;
    }
    if (!canGive) {
      setProblem(stage === 'gathering'
        ? 'Give your files once you have answered the questions about your change.'
        : 'Give your files once Office Assistant has finished what it is doing.');
      return;
    }
    hush();
    setProblem(null);
    setGiving(files.map((file) => ({ name: file.name, sent: 0 })));
    const given: string[] = [];
    const problems: string[] = [];
    for (const [index, file] of files.entries()) {
      try {
        const kept = await sendExample(file, file.name, (sent) => {
          setGiving((current) => current.map((shown, at) => (at === index ? { ...shown, sent } : shown)));
        });
        if (!given.includes(kept.name)) {
          given.push(kept.name);
        }
      } catch (failure) {
        problems.push(exampleFailure(file.name, failure instanceof ExampleRefused ? failure.status : 'failed'));
      }
    }
    setGiving([]);
    void queryClient.invalidateQueries({ queryKey: ['examples'] });
    if (problems.length > 0) {
      setProblem(problems.join(' '));
    }
    if (given.length === 0 || !sessionId) {
      return;
    }
    if (stage === 'released') {
      // Kept until the person asks for the next change, which starts it
      setGivenNext((names) => [...names.filter((name) => !given.includes(name)), ...given]);
      return;
    }
    showSaid(gaveWords(given));
    turnHadMessage.current = false;
    setTurn(true);
    setWaiting(true);
    try {
      await sendExamplesMessage(sessionId, given);
    } catch (failure) {
      setWaiting(false);
      setTurn(false);
      setProblem(messageFailure(failure instanceof AiRefused ? failure.status : 0));
    }
  };

  const pressRemove = async (name: string) => {
    try {
      await removeExample(name);
      setGivenNext((names) => names.filter((given) => given !== name));
    } catch {
      setProblem(`${name} could not be removed. Try again.`);
    }
    void queryClient.invalidateQueries({ queryKey: ['examples'] });
  };

  // Answers the AI's question, with an option or the person's own words
  const answer = async (option: string) => {
    const current = question;
    if (!sessionId || !current) {
      return;
    }
    hush();
    setQuestion(null);
    // The question stays in the conversation, with the person's answer to it
    const key = String(nextKey.current++);
    setEntries((shown) => [...shown, { key, kind: 'asked', text: current.text }]);
    showSaid(option);
    setPrompt('');
    setProblem(null);
    turnHadMessage.current = false;
    setWaiting(true);
    try {
      await answerAiQuestion(sessionId, current.id, option);
    } catch (failure) {
      setWaiting(false);
      setProblem(answerFailure(failure instanceof AiRefused ? failure.status : 0));
    }
  };

  const speaking = voice === 'listening';
  const recordable = canRecord();
  const holdingSpeech = useHoldingSpeech();
  // Nothing can be sent: no conversation yet, the AI is working and asks
  // nothing, carried words are being sent, or the change is being released
  // A prompt in final review is a fix, so it is allowed
  // While going live, the box asks the AI for advice, one question at a time
  const blocked = !sessionId || (turn && !question) || carried !== null
    || (releasing && !finalReview && !goingLive) || (goingLive && (release?.advising === true || asking));
  // Released only once the change has built and runs, with nothing under way
  const canRelease = releaseAllowed({ stage, turn, releasing, running: application?.state === 'running',
    waiting: release?.waiting });
  // Release was pressed, and waits only for the person to sign in to AWS
  const releaseAwaitsAws = releaseNeedsAws && stage === 'prototyping' && !releasing;
  // Release waits while the project changes by itself, saying why
  const waitingWords = stage === 'prototyping' && !releasing ? releaseWaiting(release?.waiting) : null;
  // Once live, and while the next change's questions are asked, both buttons
  // stay where they are, so the person sees they come back
  const nextChange = !releasing && (stage === 'released' || stage === 'gathering');
  // Files are given while prototyping, or for the next change, once nothing is
  // under way
  const showGiveButton = (stage === 'prototyping' && !releasing) || nextChange;
  const canGive = showGiveButton && stage !== 'gathering' && !blocked && voice === 'idle' && giving.length === 0;
  const showReleaseButton = (stage === 'prototyping' && !releasing && !largeChange) || nextChange;
  // Cancelled from where Release was, while running or paused
  const releaseCancellable = release?.outcome === 'running' || release?.outcome === 'paused' || release?.outcome === 'needs_aws';
  const releaseStage = release?.stage ? RELEASE_STAGES[release.stage] : undefined;
  // While going live, its steps are counted as one: the parts of the release
  // pipeline AWS sets up, then keeping the code and the pipeline's own steps
  const made = release?.parts && release.parts.of > 0
    ? { ...release.parts, words: partsMade(release.parts) }
    : null;
  const filled = release?.outcome === 'running' ? partsFilled(made) : null;
  // The release's progress, above the box, from Release pressed until it ends,
  // greyed in final review, as it waits for the person to carry it on
  const progressShown = releasing && release?.outcome !== 'cancelling';
  const progressRunning = release?.outcome === 'running';
  // Waiting for the person to sign in to AWS, to go live or to carry on
  const waitingForAws = (release?.outcome === 'needs_aws' && release.status !== 'no_region')
    || (release?.outcome === 'paused' && release.status === 'not_connected');
  // Waiting for the person, so the bar is greyed and still
  const progressWaiting = finalReview || waitingForAws;
  const progressStep = release?.stage === 'review' ? 2.5 : (releaseStage?.step ?? 0);
  const progressFilled = releaseFilled(release?.stage, progressRunning ? (release?.stageSeconds ?? 0) : 0,
    progressRunning && filled !== null ? made : null);
  // The big button sends once there is something typed, or while listening,
  // and always where the browser can not record
  const sending = speaking || !recordable || prompt.trim() !== '';

  return (
    <section
      className={dragging ? 'card workspace dropping' : 'card workspace'}
      onDragOver={(event) => {
        // Never opened by the browser in place of the page
        if (event.dataTransfer.types.includes('Files')) {
          event.preventDefault();
          setDragging(showGiveButton && stage !== 'gathering');
        }
      }}
      onDragLeave={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget as Node | null)) {
          setDragging(false);
        }
      }}
      onDrop={(event) => {
        if (event.dataTransfer.files.length > 0) {
          event.preventDefault();
          setDragging(false);
          if (showGiveButton) {
            void giveFiles(Array.from(event.dataTransfer.files));
          } else {
            setProblem(exampleFailure('Your files', 'not_prototyping'));
          }
        }
      }}
    >
      {/* A browser lets a page talk only once the person has pressed on it.
          Pressing this is that press, so the reading starts, and it goes. */}
      {holdingSpeech && (
        <button type="button" className="start-reading">
          Click to start
        </button>
      )}
      <div className="workspace-answers" aria-live="polite">
        <div className="answers">
          {entries.length === 0 && !question && !waiting && (
            <p className="detail">Office Assistant's answers will appear here.</p>
          )}
          {entries.map((entry) => (
            <p
              key={entry.key}
              ref={(shown) => {
                if (shown) {
                  shownEntries.current.set(entry.key, shown);
                } else {
                  shownEntries.current.delete(entry.key);
                }
              }}
              className={entry.own ? `${ENTRY_CLASS[entry.kind]} own-check` : ENTRY_CLASS[entry.kind]}
            >
              {entry.kind === 'tests' && entry.tests ? <TestRunLine tests={entry.tests} /> : entry.text}
            </p>
          ))}
          {question && (
            <div className="bubble ai-question" ref={questionBox}>
              <p>{question.text}</p>
              <div className="ai-options">
                {question.options.map((option) => (
                  <button key={option} type="button" onClick={() => void answer(option)}>
                    {option}
                  </button>
                ))}
              </div>
            </div>
          )}
          {waiting && working && <p className="detail ai-working">{working}</p>}
          {waiting && (
            <div className="progress-track" role="progressbar" aria-label="Office Assistant is working">
              <div className="progress-fill" />
            </div>
          )}
          {releasing && release?.outcome === 'paused' && (
            <div className="release-state">
              <p className="detail">{releasePaused(release.status)}</p>
              {faulted && <p className="detail">{faultWords(newer)}</p>}
              {release.status === 'budget_needed' && <BudgetChoice />}
              {release.status === 'domain_needed' && <DomainChoice />}
              {release.status === 'secrets_needed' && <ServicesSetUp />}
              {showsAwsSetup(release.status) && AWS_SETUP_VIDEO && (
                <p className="detail">
                  <a className="link-button" href={AWS_SETUP_VIDEO} target="_blank" rel="noreferrer">Watch how to set up AWS</a>
                </p>
              )}
            </div>
          )}
          {!releasing && live?.administratorNeeded && <Administrators first />}
          {releasing && release?.outcome === 'cancelling' && (
            <div className="release-state">
              <p className="detail">Cancelling the release, and putting your change back as it was…</p>
              <div className="progress-track" role="progressbar" aria-label="Cancelling the release">
                <div className="progress-fill" />
              </div>
            </div>
          )}
          {finalReview && (
            <div className="release-state final-review">
              <p className="detail">
                Final review: try your change, ask for a fix, or press Looks good, release.
              </p>
              {review?.summary && <p className="detail review-summary">{review.summary}</p>}
              {review && (
                <p className="detail review-figures">
                  {review.testsAdded > 0
                    ? `${review.testsAdded} ${review.testsAdded === 1 ? 'test was' : 'tests were'} added.`
                    : noTestsReason(review.noTests)}
                  {coverageWords(review.coverage)}
                </p>
              )}
            </div>
          )}
          {!turn && (!releasing || finalReview) && application?.state === 'starting' && (
            <div className="application-state">
              <p className="detail">Starting your application, so you can try it…</p>
              <div className="progress-track" role="progressbar" aria-label="Starting your application">
                <div className="progress-fill" />
              </div>
            </div>
          )}
          {!turn && (!releasing || finalReview) && application?.state === 'running' && (
            <p className="detail application-state">
              Your application is open in its own window. Try it, then say what to change.
            </p>
          )}
          {!turn && (!releasing || finalReview) && application?.state === 'failed' && (
            <p className="ai-error application-state">{applicationFailure(application.reason)}</p>
          )}
          {question && (
            <p className="detail">
              Office Assistant is waiting for your answer. Choose one above, or type or say your own below.
            </p>
          )}
        </div>
      </div>

      <div className="workspace-prompt">
        {stage === 'released' && !progressShown && (
          <section className="release-progress release-live" aria-label="Your change is live">
            <div className="release-progress-head">
              <h3 className="release-progress-stage">Your change is live</h3>
              <span className="release-elapsed">Released</span>
            </div>
            <p className="detail">Your change is live, for everyone to use.</p>
            {liveLink(live?.address) && (
              <p className="detail">
                <a className="live-link" href={liveLink(live?.address) ?? undefined} target="_blank" rel="noopener noreferrer">
                  Open your live website
                </a>{' '}
                <span className="live-address">{live?.address}</span>
              </p>
            )}
            {costs?.status === 'billing_page' && (
              <p className="detail release-costs">
                What your website costs to run is on AWS's Billing page. Open it from the menu, with See your costs.
                You can set a spend limit there, but take care: once spending reaches it, AWS pauses your website,
                and close to it, AWS may stop the new parts a release needs. So set it well above what you spend.
              </p>
            )}
            {(costs?.status === 'read' || costs?.status === 'no_budget') && (
              <p className="detail release-costs">
                What your website costs to run is in Settings, with See your costs.
              </p>
            )}
            <div className="progress-track release-track" role="progressbar" aria-label="Released"
              aria-valuemin={0} aria-valuemax={100} aria-valuenow={100}>
              <div className="progress-fill progress-made progress-still progress-done" style={{ width: '100%' }} />
            </div>
            <ol className="release-stages">
              {RELEASE_ORDER.map((id) => (
                <li key={id} className="release-stage-done">✓ {RELEASE_STAGES[id].short}</li>
              ))}
            </ol>
          </section>
        )}
        {progressShown && (
          <section className="release-progress" aria-label="Release progress">
            <div className="release-progress-head">
              <h3 className="release-progress-stage">
                {releaseStage
                  ? `Stage ${releaseStage.step} of 4: ${releaseStage.name}`
                  : finalReview
                    ? 'Final review, before stage 3 of 4'
                    : release?.stage === 'review' ? 'Final review: checking your fix' : 'Getting your change ready to go live'}
              </h3>
              <span className="release-elapsed">
                {progressRunning
                  ? `Time elapsed ${clock(release?.runSeconds ?? 0)}`
                  : progressWaiting ? 'Waiting for you'
                  : release?.outcome === 'paused' ? 'Paused' : release?.outcome === 'needs_aws' ? 'Waiting for AWS' : ''}
              </span>
            </div>
            <p className="detail release-stage-doing">
              {releaseStage
                ? releaseStage.doing
                : finalReview
                  ? 'Waiting for you to continue the release. Try your change, ask for a fix, or press Looks good, release.'
                  : release?.stage === 'review' ? REVIEW_DOING : 'Starting the release…'}
            </p>
            {progressRunning && release.status !== 'busy' && (
              <p className="detail release-doing">{releaseDoing(release.doing)}</p>
            )}
            {filled !== null && made && (
              <p className="parts-made" aria-live="polite">
                {made.words}
              </p>
            )}
            {progressRunning && deployingWords(release.deploying) && (
              <p className="parts-made parts-deploying" aria-live="polite">{deployingWords(release.deploying)}</p>
            )}
            {release?.status === 'busy' ? (
              <p className="detail">Your AI is busy, so waiting a moment, then trying again.</p>
            ) : release?.status === 'silent' ? (
              <p className="detail">Your AI stopped answering for 5 minutes, so it was asked to carry on.</p>
            ) : (
              progressRunning && release.attempt > 1 && (
                <p className="detail">{attemptWords(release.stage, release.attempt)}</p>
              )
            )}
            {release?.outcome === 'needs_aws' && <GoingLive release={release} />}
            {release?.outcome === 'paused' && release.status === 'not_connected' && <ConnectAws />}
            <div className={`progress-track release-track${progressWaiting ? ' release-waiting' : ''}`} role="progressbar"
              aria-label={finalReview
                ? 'Waiting for you to continue the release'
                : waitingForAws ? 'Waiting for you to sign in to AWS' : 'Release progress'}
              aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(progressFilled)}>
              <div className={`progress-fill progress-made${progressRunning ? '' : ' progress-still'}`}
                style={{ width: `${progressFilled}%` }} />
            </div>
            <ol className="release-stages">
              {RELEASE_ORDER.map((id) => {
                const step = RELEASE_STAGES[id].step;
                const state = step < progressStep ? 'done' : step === progressStep ? 'current' : 'to-come';
                return (
                  <li key={id} className={`release-stage-${state}`}>
                    {state === 'done' ? '✓ ' : ''}
                    {RELEASE_STAGES[id].short}
                  </li>
                );
              })}
            </ol>
          </section>
        )}
        {/* One bar across the foot: the box, then one big button. It is Speak
            while the box is empty, and Send once there is something to send.
            While listening it is Send, right under the pointer that pressed
            Speak, with Cancel beside it. Give a file is on the right of it, so
            everything the person puts in is on the one line. */}
        <div className="prompt-bar">
        <textarea
          ref={input}
          className="prompt-input"
          value={prompt}
          onChange={(event) => setPrompt(event.target.value)}
          onKeyDown={(event) => {
            if (event.key === 'Enter' && !event.shiftKey) {
              event.preventDefault();
              void send();
            }
          }}
          placeholder={
            question
              ? 'Type your own answer.'
              : goingLive
                ? 'Ask your AI for help with going live, such as how to sign in to AWS.'
                : 'For example, add a page where customers can book a time.'
          }
          aria-label="Your prompt"
          disabled={blocked || voice !== 'idle'}
        />
          {speaking && (
            <button type="button" className="bar-button danger" onClick={cancelSpeaking}>
              <CancelMark />
              <span>Cancel</span>
            </button>
          )}
          <button
            type="button"
            className="bar-button primary"
            onClick={() => void (speaking ? stopSpeaking() : sending ? send() : speak())}
            disabled={!speaking && (blocked || voice !== 'idle' || (sending && !prompt.trim()))}
          >
            {sending ? <SendMark /> : <MicrophoneMark />}
            <span>{goingLive && !speaking ? 'Get Advice' : sending ? 'Send' : 'Speak'}</span>
          </button>
          {showGiveButton && (
            <>
              <button
                type="button"
                className="bar-button secondary"
                disabled={!canGive}
                onClick={() => filePicker.current?.click()}
                title="Give Office Assistant a file you use, such as a spreadsheet of your prices or your order form, so what it builds matches how you work. You can also drop files here."
              >
                <FileMark />
                <span>Give a file</span>
              </button>
              <input
                ref={filePicker}
                type="file"
                multiple
                hidden
                aria-label="Give a file"
                onChange={(event) => {
                  const files = Array.from(event.target.files ?? []);
                  event.target.value = '';
                  void giveFiles(files);
                }}
              />
            </>
          )}
        </div>
        <div className="voice" aria-live="polite">
          {voice === 'starting' && <p className="detail">Getting your microphone ready…</p>}
          {speaking && (
            <p className="detail">
              <span className="listening-mark" aria-hidden="true" />
              Listening. {clock(spoken)}. Press Send when you have finished, or Cancel to start again.
            </p>
          )}
          {voice === 'working' && (
            <>
              <p className="detail">Turning your words into text. They will appear in the box above.</p>
              <div className="progress-track" role="progressbar" aria-label="Turning your words into text">
                <div className="progress-fill" />
              </div>
            </>
          )}
          {waiting && voice === 'idle' && <p className="detail">Office Assistant is working…</p>}
          {goingLive && (asking || release?.advising) && voice === 'idle' && (
            <>
              <p className="detail">Your AI is looking into your question…</p>
              <div className="progress-track" role="progressbar" aria-label="Your AI is answering">
                <div className="progress-fill" />
              </div>
            </>
          )}
        </div>
        {notAnswering && <p className="problem">Office Assistant is not answering. Trying again.</p>}
        {problem && <p className="problem">{problem}</p>}
        {releaseAwaitsAws && (
          <div className="release">
            <p className="detail">{releaseRefused('not_connected')}</p>
            <ConnectAws onContinue={() => void pressRelease()} canContinue={canRelease} />
          </div>
        )}
        {releaseCancellable && confirmingCancel && (
          <div className="release">
            <p className="detail">
              {cancelWarning(release?.stage)}
            </p>
            <button type="button" className="danger" onClick={() => void pressCancel()}>
              Yes, cancel the release
            </button>{' '}
            <button type="button" onClick={() => setConfirmingCancel(false)}>
              No, keep releasing
            </button>
          </div>
        )}
        {stage === 'prototyping' && !releasing && heldRelease && (
          <div className="release">
            <p className="detail">
              Another change is being released, from this computer or another, so yours waits until it goes live.
              {heldRelease.held ? ` It is: ${heldRelease.held}` : ''}
              {heldWords(heldRelease) ? ` ${heldWords(heldRelease)}` : ''} You can release yours in its place, which
              stops that release, so it is pressed again once yours is live.
            </p>
            <button type="button" className="go" onClick={() => void pressRelease(false, true)} disabled={!canRelease}>
              Release mine in its place
            </button>{' '}
            <button type="button" onClick={() => setHeldRelease(null)}>
              Not yet
            </button>
          </div>
        )}
        {stage === 'prototyping' && !releasing && largeChange && (
          <div className="release">
            <p className="detail">
              This is a large change, of {largeChange.lines.toLocaleString()} lines, where{' '}
              {largeChange.warnAt.toLocaleString()} or more is large. Releasing it takes longer, uses more of your
              plan's allowance, and leaves more for you to check before it goes live. You can still release it, or
              keep trying it and release it in smaller steps.
            </p>
            <button type="button" className="go" onClick={() => void pressRelease(true)} disabled={!canRelease}>
              Release anyway
            </button>{' '}
            <button type="button" onClick={() => setLargeChange(null)}>
              Not yet
            </button>
          </div>
        )}
        {showGiveButton && ((examples?.length ?? 0) > 0 || giving.length > 0) && (
          <div className="examples">
            <p className="detail">
              Your files, kept only on this computer. Office Assistant learns their shape, never copying what is in
              them.
            </p>
            {givenNext.length > 0 && stage === 'released' && (
              <p className="detail given-next">
                {givenNext.length === 1 ? 'Your file is' : 'Your files are'} ready. Now ask for your next change, and
                Office Assistant looks at {givenNext.length === 1 ? 'it' : 'them'} with your request.
              </p>
            )}
            <ul className="example-files">
              {(examples ?? []).filter((file) => !giving.some((shown) => shown.name === file.name)).map((file) => (
                <li key={file.name} className="example-file">
                  <span className="example-name">{file.name}</span>
                  <span className="example-size">{fileSize(file.size)}</span>
                  <button
                    type="button"
                    className="example-remove"
                    onClick={() => void pressRemove(file.name)}
                    disabled={giving.length > 0}
                    aria-label={`Remove ${file.name}`}
                    title={`Remove ${file.name} from this computer.`}
                  >
                    Remove
                  </button>
                </li>
              ))}
              {giving.map((shown) => (
                <li key={`giving-${shown.name}`} className="example-file example-giving">
                  <span className="example-name">{shown.name}</span>
                  <div className="progress-track" role="progressbar" aria-label={`Giving ${shown.name}`}
                    aria-valuenow={Math.round(shown.sent * 100)} aria-valuemin={0} aria-valuemax={100}>
                    <div className="progress-fill progress-made" style={{ width: `${Math.max(5, shown.sent * 100)}%` }} />
                  </div>
                </li>
              ))}
            </ul>
          </div>
        )}
        {dragging && <p className="detail drop-here">Drop your files to give them to Office Assistant.</p>}
        {/* A row of smaller buttons along the foot, in the style of Speak, put
            together by what they are for: first the person's application, each
            way of opening it then the messages it sent, apart from it the web the
            AI browses with them, and on the right, in green, Release, what to
            press once the change is done. */}
        <div className="foot-buttons">
          <div className="foot-group">
            <button
              type="button"
              className="foot-button"
              disabled={showingApplication}
              onClick={() => {
                setShowingApplication(true);
                void showApplication()
                  .catch(() => setProblem('Your application could not be shown. Try again.'))
                  .finally(() => window.setTimeout(() => setShowingApplication(false), 2000));
              }}
              title="Open your web site in its own window, to try it."
            >
              <ApplicationMark />
              <span>Open web site</span>
            </button>
            <Messages running={application?.state === 'running'} />
          </div>
          <button
            type="button"
            className="foot-button foot-apart"
            disabled={openingWeb}
            onClick={() => {
              setOpeningWeb(true);
              void openWeb()
                .catch(() => setProblem('The web window could not be opened. Try again.'))
                .finally(() => window.setTimeout(() => setOpeningWeb(false), 2000));
            }}
            title="Open the web window, where Office Assistant looks at websites with you, such as your business online or design ideas."
          >
            <WebMark />
            <span>Browse the web</span>
          </button>
          {releaseCancellable && !confirmingCancel && release?.outcome === 'paused' && (
            <button
              type="button"
              className="foot-button release-button"
              onClick={() => void pressRelease()}
              disabled={pressingRelease}
              title="Carry on releasing your change from where it paused."
            >
              <ReleaseMark />
              <span>{carryOnWords(release.status)}</span>
            </button>
          )}
          {releaseCancellable && !confirmingCancel && (
            /* Where Release was, in red, while the release is under way */
            <button
              type="button"
              className={release?.outcome === 'paused' ? 'foot-button cancel-button beside' : 'foot-button cancel-button'}
              onClick={() => setConfirmingCancel(true)}
              title="Stop releasing your change, putting it back as it was."
            >
              <CancelMark />
              <span>Cancel release</span>
            </button>
          )}
          {finalReview && !turn && (
            <button
              type="button"
              className="foot-button release-button"
              onClick={() => void pressRelease()}
              disabled={pressingRelease}
              title="Your change looks good, so it has its security check, then goes live."
            >
              <ReleaseMark />
              <span>Looks good, release</span>
            </button>
          )}
          {showReleaseButton && waitingWords && (
            <span className="release-taking">
              <span>{waitingWords}</span>
              <span className="progress-track" role="progressbar" aria-label={waitingWords}>
                <span className="progress-fill" />
              </span>
            </span>
          )}
          {nextChange && (
            <span className="release-next">
              {stage === 'released'
                ? 'Your change is live. Ask for your next change to release again.'
                : 'Release your change once its questions are answered and it is built.'}
            </span>
          )}
          {showReleaseButton && (
            /* Pressed once the change has built, the application is running,
               and OfficeAssistant is not working */
            <button
              type="button"
              className="foot-button release-button"
              onClick={() => void pressRelease()}
              disabled={!canRelease || releaseAwaitsAws}
              title={releaseAwaitsAws
                ? 'Your release continues once you have signed in to AWS.'
                : canRelease ? 'Get your change ready to go live.' : 'Release once your application is running.'}
            >
              <ReleaseMark />
              <span>Release</span>
            </button>
          )}
        </div>
      </div>
      {/* The foot of the page, so what is new is shown down to the box to answer in */}
      <div ref={end} />
    </section>
  );
}
