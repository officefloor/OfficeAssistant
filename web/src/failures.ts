import type { ReleaseWaiting } from './api';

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
    'Your AI could not reach the tools that build your application. Close Office Assistant, then start it again.',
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
  build_failed: 'Your application could not be built, so it can not be tried yet. Ask Office Assistant to fix it.',
  seed_not_loaded:
    "Your application's sample data could not be loaded, so it can not be tried yet. Ask Office Assistant to fix it.",
  emulator_not_started:
    'The place your application runs could not be started. Close Office Assistant, then start it again.',
  unavailable:
    'The tools that run your application are not answering. Close Office Assistant, then start it again.'
};

// The words for an application that could not be started
export function applicationFailure(reason: unknown): string {
  return typeof reason === 'string' && Object.hasOwn(APPLICATION, reason)
    ? APPLICATION[reason]
    : 'Your application could not be started, so it can not be tried yet. Ask Office Assistant to fix it.';
}

// Why a stage of the release did not pass, by the stage and its fixed status
const RELEASE: Record<string, string> = {
  'tests/no_tests': 'No tests could be written for your change.',
  'tests/not_testing_change': 'The tests written did not test your change.',
  'tests/check_failed': 'The tests written for your change did not pass.',
  'tests/main_conflict': 'Your code kept in your AWS account changed while you made your change, in a way that could not be joined with it.',
  'tests/release_taken': 'Another change was released in place of yours.',
  'clean_code/release_taken': 'Another change was released in place of yours.',
  'security/release_taken': 'Another change was released in place of yours.',
  'review/release_taken': 'Another change was released in place of yours.',
  'going_live/release_taken': 'Another change was released in place of yours.',
  'tests/joining_main': 'Other changes went live while you made yours, and could not be joined with it by themselves. Your AI is joining them now, then tells you what changed, so you can try your change with them.',
  'clean_code/tests_changed': 'Making your change again cleanly changed its tests.',
  'clean_code/no_summary': 'Making your change again cleanly did not say what changed.',
  'clean_code/store_shape_changed': 'Your change would stop your application reading what it already keeps.',
  'clean_code/migration_changed': 'Your change would change how your live application\'s database was already set up.',
  'clean_code/migration_missing': 'Your change would leave out how your live application\'s database was already set up.',
  'clean_code/migration_out_of_order': 'Your change would set up your database in an order it can not be set up in.',
  'clean_code/migration_refused': 'Your change would set up your database in a way AWS does not allow.',
  'clean_code/schema_cleaned_too_soon': 'Your change would remove from your database what your live application still uses, while it is being replaced.',
  'clean_code/schema_not_checked': 'Your change could not be checked against what your live application keeps in its database.',
  'going_live/migration_changed': 'Another release changed your database since your change was checked, so it was not put live.',
  'going_live/migration_missing': 'Another release changed your database since your change was checked, so it was not put live.',
  'going_live/migration_out_of_order': 'Another release changed your database since your change was checked, so it was not put live.',
  'going_live/schema_not_checked': 'Your change could not be checked against what your live application keeps in its database, so it was not put live.',
  'clean_code/check_failed': 'Your change, made again cleanly, did not pass its tests.',
  'clean_code/quality_failed': 'Your change, made again cleanly, did not meet the rules for good code.',
  'security/no_report': 'The security check did not say what it found.',
  'security/not_fixed': 'The security check found a problem that could not be fixed.',
  'security/not_attacked': 'The security check did not try every part of the application, signed out and as each kind of user.',
  'security/no_test': 'A security problem was fixed without a test to keep it fixed.',
  'security/tests_changed': 'Fixing what the security check found changed the tests.',
  'security/check_failed': 'Your change did not pass its tests once made safe.',
  'security/quality_failed': 'Your change, once made safe, did not meet the rules for good code.',
  'review/too_many_fixes': 'Your fixes changed too much to go live safely.',
  'going_live/deploy_failed': 'Your application could not be put on AWS, so it stays as it was.',
  'going_live/image_not_found': 'AWS could not find what it needs to put this version of your application live, so it stays as it was.',
  'going_live/push_failed': 'Your code could not be kept in your AWS account.',
  'going_live/not_connected': 'AWS was not connected.',
  'review/check_failed': 'Your fix did not pass its tests.',
  'review/quality_failed': 'Your fix did not meet the rules for good code.'
};

// What is kept is checked again after the security stage and final review's fixes, in the same words
for (const status of ['store_shape_changed', 'migration_changed', 'migration_missing', 'migration_out_of_order',
  'migration_refused', 'schema_cleaned_too_soon', 'schema_not_checked']) {
  RELEASE[`security/${status}`] = RELEASE[`clean_code/${status}`];
  RELEASE[`review/${status}`] = RELEASE[`clean_code/${status}`];
}

// Back from final review or after it, the change keeps the change made again cleanly, and its fixes
const REVIEW_BACK = 'Your change, made again cleanly with its fixes, is back to being tried, so you can keep trying it, then press Release again.';

// From final review on, going back keeps the change made again cleanly
function isReviewed(stage: unknown): boolean {
  return stage === 'review' || stage === 'security' || stage === 'going_live' || stage === 'ready';
}

const RELEASE_BACK = 'Your change is back as it was, so you can keep trying it, then press Release again.';

// The words for a release that went back to prototyping
export function releaseFailure(stage: unknown, status: unknown): string {
  const key = `${String(stage)}/${String(status)}`;
  // A status only met at an earlier stage, should a later stage ever meet it, has that stage's words
  const earlier = `clean_code/${String(status)}`;
  const why = Object.hasOwn(RELEASE, key) ? RELEASE[key]
    : Object.hasOwn(RELEASE, earlier) ? RELEASE[earlier]
      : 'Your change could not be made ready to go live.';
  if (key === 'tests/joining_main') {
    // Nothing of the change was lost, and the person tries it with what went live
    return `${why} Once you have tried it, press Release again.`;
  }
  return `${why} ${isReviewed(stage) ? REVIEW_BACK : RELEASE_BACK}`;
}

// What to do about a paused release, by the AI's fixed reason. All done so far is kept.
const PAUSED: Record<string, string> = {
  signed_out: 'Your AI needs you to sign in again. Sign in, then press Carry on.',
  billing: "Your AI's account could not pay for this. Check your account with the AI's provider, then press Carry on.",
  busy: 'Your AI is busy. Press Carry on again in a moment, when it may be less busy.',
  silent: 'Your AI stopped answering, twice. Press Carry on to ask it again.',
  not_connected: 'Your AWS sign in ended. A window has opened for you to sign in to AWS again. Going live carries on by itself once you are signed in.',
  free_account_plan: "Your AWS account is on AWS's Free plan, so your application can not go live yet. "
    + "In the AWS window that has opened, sign in with your account's root user, the email address you made it with, "
    + 'then in Billing and Cost Management press Upgrade plan to move to the Paid plan. '
    + 'Upgrading costs nothing by itself, and any credits you have are kept. Your application still uses '
    + "CloudFront's free price plan. Once upgraded, press Continue release.",
  no_free_plan_left: "Your AWS account already has 3 applications on CloudFront's free price plan, the most AWS allows. "
    + 'Remove one you no longer need, in the web window that has opened, then press Continue release.',
  operations_newer: "Your application's release pipeline was set up by a newer Office Assistant, so this one leaves it as it is. "
    + 'Start Office Assistant again to update it, then press Carry on.',
  in_aws: 'Your application could not be put live, as something in your AWS account needs changing. '
    + 'Your AI has looked into why, and said what to change. Make those changes in the web window, '
    + 'then press Try again. Your change is kept.',
  budget_needed: 'Choose a running budget for your AWS account, so AWS emails you if it costs more than you expect. '
    + '$10 a month is suggested. Change it to any amount, then press Set budget. Or press Continue release to go on without one, '
    + 'and set it later from Settings.',
  domain_needed: 'Choose where your application is found on the internet. You can buy a domain name through AWS, '
    + 'use one you already have, or keep the address AWS gives, which costs nothing and can be changed later. '
    + 'Your AI can help you choose. Once chosen, press Continue release.',
  address_changed: 'You changed where your application is found, and a service outside AWS, such as signing in with Google, '
    + 'was given its old address. Your AI is guiding you through adding the new one in the web window. '
    + 'Once added, press Continue release.',
  secrets_needed: 'Your application uses a service outside AWS that needs setting up for its release, such as signing in '
    + 'with Google. Your AI is guiding you through it in the web window. Give each secret below, which is saved '
    + 'straight to your AWS account and never seen by your AI, then press Continue release.',
  set_up_failed: 'The release pipeline could not be set up in your AWS account. Your AI has looked into why, '
    + 'and said what to change. Make those changes in the web window that has opened, '
    + 'then press Try again. Nothing has gone live, and your change is kept.',
  officeassistant_fault: 'Office Assistant itself went wrong while checking your change. '
    + 'This is a fault in Office Assistant, not your change. Your AI has said what it found.'
};

// Whether a newer OfficeAssistant is out, read from the configuration it was started from
export type Newer = 'newer' | 'current' | 'not_known';

// What to do once OfficeAssistant itself went wrong, as only a newer one can mend it
export function faultWords(newer: Newer | null | undefined): string {
  return newer === 'newer'
    ? 'A newer Office Assistant is out, which may mend this. Start Office Assistant again, as you did the first time, '
      + 'to get it, then press Try again.'
    : 'No fix is out yet. Try again later, or start Office Assistant again.';
}

// Paused for the person to do something in AWS, so carrying on says what they did
const PAUSED_FOR_AWS = new Set(['free_account_plan', 'no_free_plan_left']);

// The words of the button that carries on a paused release
export function carryOnWords(status: unknown): string {
  if (status === 'free_account_plan') {
    return "Continue release, once I've upgraded";
  } else if (status === 'set_up_failed' || status === 'in_aws' || status === 'officeassistant_fault') {
    return 'Try again';
  }
  return typeof status === 'string'
    && (PAUSED_FOR_AWS.has(status) || status === 'secrets_needed' || status === 'domain_needed' || status === 'budget_needed'
      || status === 'address_changed')
    ? 'Continue release'
    : 'Carry on';
}

// A short video showing how to set up AWS to get going: making the account,
// then upgrading it to the Paid plan. Shown once it is published.
export const AWS_SETUP_VIDEO: string | null = null;

// Whether a paused release is shown the video on setting up AWS
export function showsAwsSetup(status: unknown): boolean {
  return status === 'free_account_plan';
}

// The words for a paused release
export function releasePaused(status: unknown): string {
  const what = typeof status === 'string' && Object.hasOwn(PAUSED, status)
    ? PAUSED[status]
    : 'Press Carry on to go on.';
  return `Your release is paused, with everything done so far kept. ${what}`;
}

// The words for a release the person cancelled
export function releaseCancelled(stage: unknown): string {
  return `The release was cancelled. ${isReviewed(stage) ? REVIEW_BACK : RELEASE_BACK}`;
}

// What cancelling loses, asked before the person cancels
export function cancelWarning(stage: unknown): string {
  return isReviewed(stage)
    ? 'Cancel the release? Your change, made again cleanly with its fixes, goes back to being tried. Releasing again starts from the beginning, using your AI again for every step.'
    : 'Cancel the release? Everything done so far is lost. Releasing again starts from the beginning, using your AI again for every step.';
}

// The words for a change that went live. Where it is live is in the live
// panel above the box, with its link.
export const RELEASE_LIVE = 'Your change is live, for everyone to use.';

// What going live waits for the person to do: connect to AWS
export function needsAws(status: unknown): string {
  return status === 'not_connected'
    ? 'An AWS account is needed for Office Assistant to deploy your application, for everyone to use. '
      + 'A window has opened for you to sign in to AWS, or to create an account. '
      + 'Going live carries on by itself once you are signed in.'
    : 'Getting ready to go live…';
}

// What the person does in final review, once the change is made again cleanly
export const FINAL_REVIEW = 'Your change is made again cleanly, and is open in its window. Try it a last time. '
  + 'If something is not right, say what to change, and it is fixed and checked. '
  + 'When it looks good, press Looks good, release. It then has its security check, and goes live.';

// What the person does once a fix in final review passed its checks
export const FIX_CHECKED = 'Your fix passed its checks, and is open in its window. Try it again. '
  + 'Ask for another fix, or press Looks good, release when it looks good.';

// Why no test was needed, by the fixed reason in tests.json
const NO_TESTS: Record<string, string> = {
  looks_only: 'No test was needed, as only how it looks changed.'
};

export function noTestsReason(reason: unknown): string {
  return typeof reason === 'string' && Object.hasOwn(NO_TESTS, reason) ? NO_TESTS[reason] : 'No test was needed.';
}

// Why a release could not be started, by its fixed reason
const REFUSED: Record<string, string> = {
  not_prototyping: 'There is no change to release yet.',
  not_reviewed: 'Your fix is still being made or checked. Press Looks good, release once it is ready.',
  release_deploying: 'Another change is going live right now. Press Release again once it is live.',
  syncing: 'What went live meanwhile is being brought into your change. Press Release again in a moment.',
  joining: 'Your AI is still joining your change with what went live. Try it once it is done, then press Release again.',
  removing_from_aws: 'Your application is being removed from AWS. Press Release again once it is done.',
  release_not_read: 'Whether another change is being released could not be read from your AWS account, so yours '
    + 'was not started. Press Release again.',
  not_connected: 'Releasing first reads what is live in your AWS account, so nothing already there is changed. '
    + 'A window has opened for you to sign in to AWS, or to create an account. Once you are signed in, press Sign in complete, continue.'
};

// How far another change's release has got, as the person sees its stages
const HELD_STAGE: Record<string, string> = {
  tests: 'writing its tests',
  clean_code: 'being made again cleanly',
  review: 'in final review',
  security: 'checking it is safe from attack',
  going_live: 'going live'
};

// Who is releasing another change, when they started, and how far it got, so
// the person can ask them, or see it was them on another computer, before
// deciding to wait or release theirs in its place
export function heldWords(held: {
  person?: string | null; you?: boolean; started?: string | null; stage?: string | null
}): string {
  const who = held.you ? 'by you, on this computer or another' : held.person ? `by ${held.person}` : null;
  const at = held.started ? new Date(held.started) : null;
  const when = at && !Number.isNaN(at.getTime())
    ? at.toLocaleString(undefined, { day: 'numeric', month: 'long', hour: 'numeric', minute: '2-digit' })
    : null;
  const stage = held.stage ? HELD_STAGE[held.stage] : undefined;
  const started = [who && `It was started ${who}`, when && `${who ? '' : 'It was started '}on ${when}`]
    .filter(Boolean).join(' ');
  return [started && `${started}.`, stage && `It is ${stage}.`].filter(Boolean).join(' ');
}

// The words for a release that could not be started
export function releaseRefused(reason: unknown): string {
  return typeof reason === 'string' && Object.hasOwn(REFUSED, reason)
    ? REFUSED[reason]
    : 'Your change could not be released. Try again.';
}

// Why an administrator was not added, by its fixed reason
const ADMINISTRATOR: Record<string, string> = {
  not_signed_in: 'You are not signed in to your application in the web window yet. Sign in there, then press Add me again.',
  not_connected: 'Your AWS sign in ended. Connect to AWS from the menu, then try again.',
  not_deployed: 'Your application is not live yet, so an administrator is added once it is released.',
  no_such_way: 'Your application no longer signs in that way. Choose another.'
};

export function administratorRefused(reason: unknown, said: string | null = null): string {
  if (reason === 'not_valid') {
    return `${said ?? 'That is not valid'}. Check it, then press Add again.`;
  }
  return typeof reason === 'string' && Object.hasOwn(ADMINISTRATOR, reason)
    ? ADMINISTRATOR[reason]
    : 'The administrator could not be added. Try again.';
}

// Why a secret was not saved, in plain words
export function secretRefused(reason: unknown, said: string | null): string {
  if (reason === 'not_valid') {
    return `${said ?? 'That is not valid'}. Check it, then press Save again.`;
  } else if (reason === 'not_connected') {
    return 'Your AWS sign in ended. Sign in to AWS again, then press Save again.';
  } else if (reason === 'not_needed') {
    return 'That is no longer needed.';
  }
  return 'It could not be saved. Press Save to try again.';
}

// How many of going live's steps are done, so a long wait is seen moving on
export function partsMade(parts: { done: number; of: number } | null | undefined): string {
  if (!parts || parts.of <= 0) {
    return '';
  }
  return `${parts.done} of ${parts.of} steps done`;
}

// How many of the application's parts AWS has made, within the one step that
// takes the longest, so it is seen moving on
export function deployingWords(parts: { done: number; of: number } | null | undefined): string {
  return !parts || parts.of <= 0 ? '' : `AWS has made ${parts.done} of ${parts.of} parts of your application`;
}

// Trying again, in words. Going live tries again after the person changed
// something in AWS, or signed in again, so it never says the try failed.
export function attemptWords(stage: string | null | undefined, attempt: number): string {
  return stage === 'going_live'
    ? `Putting it live again, try ${attempt} of 3.`
    : `The last try did not pass, so trying again, ${attempt} of 3.`;
}

// Why a stage of the release is being done again, said in the conversation as it
// starts again, or null when it is not. OfficeAssistant first runs tests that
// fail once more, in case one only failed by chance. After that, or for anything
// else that did not pass, the AI does the stage again in another try. Going live
// says why itself, as the AI looks into it.
export function againWords(
  stage: string | null | undefined,
  doing: string | null | undefined,
  status: string | null | undefined,
  attempt: number
): string | null {
  if (doing === 'checking_again') {
    return 'Not every test passed. Running them once more, in case it was only a one-off problem.';
  }
  if (stage === 'going_live' || !status || status === 'busy' || status === 'silent') {
    return null;
  }
  const tries = attempt > 1 ? ` Try ${attempt} of 3.` : '';
  if (stage === 'security' && status === 'not_fixed') {
    // Its one follow up is in the same try
    return `The security check found a problem that still needs fixing, so your AI is fixing it.${tries}`;
  }
  if (attempt < 2) {
    return null;
  }
  if (status === 'check_failed') {
    return `The tests still did not pass, so your AI is finding out why and fixing it. The tests then run again.${tries}`;
  }
  if (status === 'quality_failed') {
    return `The tests passed, but the code did not meet the rules for good code, so your AI is fixing it. The tests then run again.${tries}`;
  }
  if (status === 'not_attacked') {
    return 'The security check missed some parts of your application, or some kinds of user, so your AI is doing it again '
      + `to try them all. Nothing is wrong with your application.${tries}`;
  }
  const why = [`${stage}/${status}`, `clean_code/${status}`].find((key) => Object.hasOwn(RELEASE, key));
  return why
    ? `${RELEASE[why]} So your AI is trying again.${tries}`
    : `Your AI did not finish that try, so it is trying again.${tries}`;
}

// Why the tests run once the AI has finished, as it often ran them itself, so
// they never seem to run twice for nothing. The AI's word is never taken.
export const OWN_CHECK = 'Your AI has finished this part. Office Assistant is now running the tests itself, '
  + 'to be sure they pass.';

// Whether a run of the tests is OfficeAssistant's own, not the last one seen
// before it began checking, which may be read a moment late
export function isOwnCheck(doing: string | null | undefined, tests: { run: string | null; state: string | null } | null | undefined,
  before: string | null): boolean {
  return doing === 'checking' && !!tests?.run && tests.state === 'running' && tests.run !== before;
}

// The release's four stages, in order, each a quarter of its bar, with the
// minutes a stage often takes, so the bar moves on slowly through its quarter
const RELEASE_QUARTERS: Record<string, { step: number; minutes: number }> = {
  tests: { step: 1, minutes: 10 },
  clean_code: { step: 2, minutes: 10 },
  security: { step: 3, minutes: 15 },
  going_live: { step: 4, minutes: 15 }
};

// How far the release's bar is filled, as a percentage: a quarter for each
// stage done, and within the stage's own quarter the parts AWS has made, or
// else the time taken, slowing as it goes so it never reaches the next stage's
// quarter before that stage starts. Final review is half way, as the first
// two stages are done.
export function releaseFilled(
  stage: string | null | undefined,
  stageSeconds: number,
  made?: { done: number; of: number } | null
): number {
  if (stage === 'review') {
    return 50;
  }
  const quarter = stage ? RELEASE_QUARTERS[stage] : undefined;
  if (!quarter) {
    return 0;
  }
  const within = made && made.of > 0
    ? Math.min(1, made.done / made.of)
    : 1 - Math.exp(-Math.max(0, stageSeconds) / (quarter.minutes * 60));
  return 25 * (quarter.step - 1) + 25 * Math.min(0.95, Math.max(0.02, within));
}

// How far the progress bar is filled for the parts made, as a percentage, or
// null when no parts are told, so the bar keeps sliding back and forth. A
// sliver shows before the first part, so the bar is seen to be under way.
export function partsFilled(parts: { done: number; of: number } | null | undefined): number | null {
  if (!parts || parts.of <= 0) {
    return null;
  }
  return Math.max(3, Math.min(100, (100 * parts.done) / parts.of));
}

// The live application's address to open, only ever a web address over HTTPS,
// so nothing else is opened from the page, or null when not live
export function liveLink(address: string | null | undefined): string | null {
  if (!address) {
    return null;
  }
  try {
    const url = new URL(address);
    return url.protocol === 'https:' ? url.href : null;
  } catch {
    return null;
  }
}

// Why a file the person gave was not taken
const EXAMPLES: Record<string, string> = {
  too_large: 'That file is larger than 10 MB, so it can not be given. Give a smaller one, or only part of it.',
  not_named: 'That file has no name Office Assistant can keep. Rename it, then give it again.',
  not_prototyping: 'Files are given while your change is being tried, before you release it.',
  not_found: 'That file was not given in full. Give it again.',
  failed: 'That file could not be given. Try again.'
};

// The words for a file that was not given. A status not known here is treated as failed.
export function exampleFailure(name: string, status: unknown): string {
  const words = (typeof status === 'string' && Object.hasOwn(EXAMPLES, status)) ? EXAMPLES[status] : EXAMPLES.failed;
  return `${name}: ${words}`;
}

// How large a file is, in plain words
export function fileSize(size: number): string {
  if (size < 1024) {
    return `${size} bytes`;
  }
  if (size < 1024 * 1024) {
    return `${Math.round(size / 1024)} KB`;
  }
  return `${(size / (1024 * 1024)).toFixed(1)} MB`;
}

// What the person is shown having said, as they gave files
export function gaveWords(names: string[]): string {
  if (names.length === 1) {
    return `I gave you the file ${names[0]}.`;
  }
  return `I gave you the files ${names.slice(0, -1).join(', ')} and ${names[names.length - 1]}.`;
}

// The next change's first request, with the files given for it, which the AI
// looks at as it asks its questions
export function withFiles(text: string, names: string[]): string {
  if (names.length === 0) {
    return text;
  }
  return `${text}${/[.!?]$/.test(text) ? '' : '.'} ${gaveWords(names)}`;
}

// Every status that reaches the person, with its words, by where it is from.
// The end to end tests check each is shown in at least one test. A release that
// went back is given its whole message, as statuses of different stages share
// their first words.
export const WORDS: Record<string, Record<string, string>> = {
  turn: REASONS,
  application: APPLICATION,
  release: Object.fromEntries(Object.keys(RELEASE).map((key) => {
    const [stage, status] = key.split('/');
    return [key, releaseFailure(stage, status)];
  })),
  paused: PAUSED,
  noTests: NO_TESTS,
  refused: REFUSED,
  administrator: ADMINISTRATOR,
  examples: EXAMPLES
};

// What the person is told while Release waits, as the project is changing by itself
export const RELEASE_WAITING: Record<ReleaseWaiting, string> = {
  taking_in: 'Taking in what went live…',
  removing_from_aws: 'Removing your application from AWS…'
};

// Released only once the change is tried, built and running, with nothing
// under way, so the server never has to refuse it
export function canRelease(state: {
  stage: string | null;
  turn: boolean;
  releasing: boolean;
  running: boolean;
  waiting: ReleaseWaiting | null | undefined;
}): boolean {
  return state.stage === 'prototyping' && !state.turn && !state.releasing && state.running && !state.waiting;
}

// What the person is told while Release waits, or null
export function releaseWaiting(waiting: ReleaseWaiting | null | undefined): string | null {
  return waiting ? RELEASE_WAITING[waiting] : null;
}
