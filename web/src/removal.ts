import type { RemovalPart } from './api';

// The words for removing the application from AWS. The server answers only
// states and fixed statuses, so all the words are here.

// The warning, shown before anything is removed, and again once removed
export const REMOVAL_WARNING = [
  'This removes your application from AWS for good. Its web site, its data, its files, its users, '
    + 'its release pipeline and everything listed below are deleted, and can not be got back.',
  'It is best effort. It finds only what OfficeAssistant made, by the names it gives them now. '
    + 'Anything you changed or added yourself in AWS, or that an older version named another way, may be left, '
    + 'and may keep costing money.',
  'Check in the AWS console yourself that everything is gone. You are responsible for your AWS account.'
];

const KINDS: Record<string, string> = {
  stack: 'Part of your application',
  repository: 'Your code kept in AWS',
  bucket: 'Files',
  table: 'Data',
  log_group: 'Logs',
  role: 'Permissions',
  secret: 'Secret'
};

// One part found, in plain words, with its name in AWS
export function removalPart(part: RemovalPart): string {
  const kind = Object.hasOwn(KINDS, part.kind) ? KINDS[part.kind] : 'Something';
  return `${kind}: ${part.name}${part.region ? ` in ${part.region}` : ''}`;
}

// The parts listed to remove, leaving out the code kept in AWS, which the person chooses
export function removalParts(found: RemovalPart[]): RemovalPart[] {
  return found.filter((part) => part.kind !== 'repository');
}

// Whether the code is kept in AWS, so the person chooses whether it goes too
export function hasCodeInAws(found: RemovalPart[]): boolean {
  return found.some((part) => part.kind === 'repository');
}

// Why some of it could not be removed, by its fixed status
const FAILURES: Record<string, string> = {
  not_connected: 'Your AWS sign in ended. Connect to AWS from the menu, then press Remove from AWS again.',
  stack_not_removed: 'Part of your application could not be removed, so what comes after it is still in AWS.',
  partly_removed: 'Your application was removed, but some of what it left in AWS could not be.'
};

export function removalFailure(failure: string | null): string {
  return failure !== null && Object.hasOwn(FAILURES, failure)
    ? FAILURES[failure]
    : 'Your application could not be removed from AWS. Try again.';
}

// Why a step could not start, by its fixed reason
const REFUSED: Record<string, string> = {
  busy: 'Removing from AWS is already under way.',
  releasing: 'A release is under way. Finish or cancel it, then press Remove from AWS again.',
  not_connected: 'Connect to AWS from the menu, then press Remove from AWS again.',
  no_project: 'Open the project to remove first.',
  not_listed: 'Press Remove from AWS again to see what would be removed.',
  wrong_name: 'Type the name of your application exactly as shown.',
  not_failed: 'Nothing needs help.'
};

export function removalRefused(reason: string): string {
  return Object.hasOwn(REFUSED, reason) ? REFUSED[reason] : 'That could not be done. Try again.';
}
