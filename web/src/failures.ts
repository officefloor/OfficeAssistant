// The words the person sees when the AI fails. The AI sends only a status or
// a fixed reason, as its interface says, so every word is chosen here.

// Why a turn failed, as the AI's error event gives it
const REASONS: Record<string, string> = {
  signed_out: 'Your AI needs you to sign in again. Press Sign in at the top, then send your message again.',
  billing: "Your AI's account could not pay for this. Check your account with the AI's provider, then try again.",
  busy: 'Your AI is busy right now. Wait a moment, then send your message again.',
  too_many_steps: 'Your AI stopped, as the change took many steps. Send "Continue" to carry on.',
  not_understood: 'Your AI could not take that request. Try saying it another way.',
  unanswered: 'Your AI stopped, as its question was not answered. Send your message again when you are ready.',
  tools_unavailable:
    'Your AI could not reach the tools that build your application. Close OfficeAssistant, then start it again.',
  failed: 'Your AI could not finish. Try again.'
};

// The words for a failed turn. A reason not known here is treated as failed.
export function turnFailure(reason: unknown): string {
  return (typeof reason === 'string' && Object.hasOwn(REASONS, reason)) ? REASONS[reason] : REASONS.failed;
}

// The words for a message the AI would not take
export function messageFailure(status: number): string {
  if (status === 409) {
    return REASONS.signed_out;
  }
  if (status === 404) {
    return 'This conversation has ended. Reload the page to start a new one.';
  }
  return 'Your message could not be sent. Try again.';
}

// The words for a change that could not be started
export function changeFailure(reason: unknown): string {
  if (reason === 'questions_unavailable') {
    return 'The questions for your change could not be read. Check you are online, then send again.';
  }
  return 'Your change could not be started. Try again.';
}

// The words for an answer the AI would not take
export function answerFailure(status: number): string {
  if (status === 404) {
    return 'That question is no longer waiting for an answer.';
  }
  return 'Your answer could not be sent. Try again.';
}

// Why the application could not be started for the person to try, as
// OfficeBuild's run gives it
const APPLICATION: Record<string, string> = {
  build_failed: 'Your application could not be built, so it can not be tried yet. Ask OfficeAssistant to fix it.',
  seed_not_loaded:
    "Your application's sample data could not be loaded, so it can not be tried yet. Ask OfficeAssistant to fix it.",
  emulator_not_started:
    'The place your application runs could not be started. Close OfficeAssistant, then start it again.',
  unavailable:
    'The tools that run your application are not answering. Close OfficeAssistant, then start it again.'
};

// The words for an application that could not be started
export function applicationFailure(reason: unknown): string {
  return typeof reason === 'string' && Object.hasOwn(APPLICATION, reason)
    ? APPLICATION[reason]
    : 'Your application could not be started, so it can not be tried yet. Ask OfficeAssistant to fix it.';
}

// Why a stage of the release did not pass, by the stage and its fixed status
const RELEASE: Record<string, string> = {
  'tests/no_tests': 'No tests could be written for your change.',
  'tests/check_failed': 'The tests written for your change did not pass.',
  'clean_code/tests_changed': 'Making your change again cleanly changed its tests.',
  'clean_code/no_summary': 'Making your change again cleanly did not say what changed.',
  'clean_code/check_failed': 'Your change, made again cleanly, did not pass its tests.',
  'security/no_report': 'The security check did not say what it found.',
  'security/not_fixed': 'The security check found a problem that could not be fixed.',
  'security/tests_changed': 'Fixing what the security check found changed the tests.',
  'security/check_failed': 'Your change did not pass its tests once made safe.'
};

const RELEASE_BACK = 'Your change is back as it was, so you can keep trying it, then press Release again.';

// The words for a release that went back to prototyping
export function releaseFailure(stage: unknown, status: unknown): string {
  if (status === 'signed_out') {
    return 'Your AI needs you to sign in again. Press Sign in at the top, then press Release again. '
      + 'Your change is back as it was.';
  }
  if (status === 'billing') {
    return "Your AI's account could not pay for this. Check your account with the AI's provider, "
      + 'then press Release again. Your change is back as it was.';
  }
  const key = `${String(stage)}/${String(status)}`;
  const why = Object.hasOwn(RELEASE, key) ? RELEASE[key] : 'Your change could not be made ready to go live.';
  return `${why} ${RELEASE_BACK}`;
}

// The words for a release that could not be started
export function releaseRefused(reason: unknown): string {
  if (reason === 'not_prototyping') {
    return 'There is no change to release yet.';
  }
  return 'Your change could not be released. Try again.';
}
