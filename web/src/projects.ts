// Words and names for the person's projects. The server sends only states and
// fixed reasons, so every word is chosen here.

// Why a project could not be set up, started or chosen
const REASONS: Record<string, string> = {
  unpack_failed:
    'Office Assistant could not get what it needs to set up your application. Check you are connected to the internet, then try again.',
  plugin_not_matching: 'This version of Office Assistant can not set up an application. Update Office Assistant, then try again.',
  name_not_valid: 'That name can not be used. Use letters, numbers and spaces, starting with a letter.',
  already_exists: 'There is already a project of that name. Choose another name.',
  not_found: 'That project is no longer there.',
  failed: 'Your application could not be set up. Try again.'
};

// The words for a reason. A reason not known here is treated as failed.
export function projectFailure(reason: unknown): string {
  return (typeof reason === 'string' && Object.hasOwn(REASONS, reason)) ? REASONS[reason] : REASONS.failed;
}

// The name of a project, from the words the person typed: lower case letters,
// digits and hyphens, starting with a letter, up to 40 long
export function projectName(typed: string): string {
  return typed
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^[^a-z]+/, '')
    .slice(0, 40)
    .replace(/-+$/, '');
}
