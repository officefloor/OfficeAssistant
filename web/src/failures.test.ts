import { describe, expect, it } from 'vitest';
import {
  attemptWords,
  againWords,
  isOwnCheck,
  OWN_CHECK,
  deployingWords,
  exampleFailure,
  fileSize,
  gaveWords,
  withFiles,
  heldWords,
  carryOnWords,
  liveLink,
  partsFilled,
  partsMade,
  releaseFailure,
  releaseFilled,
  secretRefused,
  administratorRefused,
  releasePaused,
  releaseRefused,
  showsAwsSetup,
  canRelease,
  faultWords,
  releaseWaiting
} from './failures';

describe('a release paused for the AWS account', () => {
  it('says to upgrade to the Paid plan, then continue', () => {
    const words = releasePaused('free_account_plan');
    expect(words).toContain('Upgrade plan');
    expect(words).toContain('costs nothing by itself');
    expect(words).toContain('press Continue release');
    expect(carryOnWords('free_account_plan')).toBe("Continue release, once I've upgraded");
    expect(showsAwsSetup('free_account_plan')).toBe(true);
  });

  it('says when the account has no free price plan left', () => {
    expect(releasePaused('no_free_plan_left')).toContain('the most AWS allows');
    expect(carryOnWords('no_free_plan_left')).toBe('Continue release');
    expect(showsAwsSetup('no_free_plan_left')).toBe(false);
  });

  it('tries the release pipeline again once looked into, and waits for a newer one', () => {
    expect(carryOnWords('set_up_failed')).toBe('Try again');
    expect(releasePaused('set_up_failed')).toContain('web window');
    expect(releasePaused('free_account_plan')).toContain('AWS window');
    expect(releasePaused('in_aws')).toContain('press Try again');
    expect(carryOnWords('in_aws')).toBe('Try again');
    expect(releasePaused('secrets_needed')).toContain('never seen by your AI');
    expect(carryOnWords('secrets_needed')).toBe('Continue release');
    expect(releasePaused('domain_needed')).toContain('keep the address AWS gives');
    expect(carryOnWords('domain_needed')).toBe('Continue release');
    expect(releasePaused('address_changed')).toContain('adding the new one');
    expect(carryOnWords('address_changed')).toBe('Continue release');
    expect(releasePaused('operations_newer')).toContain('Start Office Assistant again');
    expect(carryOnWords('operations_newer')).toBe('Carry on');
  });

  it('carries on otherwise', () => {
    expect(carryOnWords('busy')).toBe('Carry on');
    expect(carryOnWords(null)).toBe('Carry on');
  });
});

describe("going live's steps", () => {
  it('says how many are done, so a long wait is seen moving on', () => {
    expect(partsMade({ done: 5, of: 12 })).toBe('5 of 12 steps done');
    expect(partsMade({ done: 0, of: 4 })).toBe('0 of 4 steps done');
  });

  it("says how many of the application's parts AWS has made", () => {
    expect(deployingWords({ done: 12, of: 30 })).toBe('AWS has made 12 of 30 parts of your application');
    expect(deployingWords({ done: 0, of: 0 })).toBe('');
    expect(deployingWords(null)).toBe('');
  });

  it('says nothing when none are told', () => {
    expect(partsMade(null)).toBe('');
    expect(partsMade(undefined)).toBe('');
    expect(partsMade({ done: 0, of: 0 })).toBe('');
  });

  it('fills the progress bar for the steps done', () => {
    expect(partsFilled({ done: 13, of: 13 })).toBe(100);
    expect(partsFilled({ done: 1, of: 4 })).toBe(25);
    expect(partsFilled({ done: 0, of: 13 })).toBe(3);
    expect(partsFilled(null)).toBeNull();
    expect(partsFilled({ done: 0, of: 0 })).toBeNull();
  });
});

describe('opening the live application', () => {
  it('opens its address over HTTPS', () => {
    expect(liveLink('https://dju5svld4ea3p.cloudfront.net')).toBe('https://dju5svld4ea3p.cloudfront.net/');
  });

  it('opens nothing when not live, or not a web address over HTTPS', () => {
    expect(liveLink(null)).toBeNull();
    expect(liveLink(undefined)).toBeNull();
    expect(liveLink('')).toBeNull();
    expect(liveLink('http://example.com')).toBeNull();
    expect(liveLink('javascript:alert(1)')).toBeNull();
    expect(liveLink('not an address')).toBeNull();
  });
});

describe('main moved on while the change was made', () => {
  it('says the AI joins them, and to try it before releasing again', () => {
    const words = releaseFailure('tests', 'joining_main');
    expect(words).toContain('Your AI is joining them now');
    expect(words).toContain('Once you have tried it, press Release again.');
    expect(releaseRefused('joining')).toContain('still joining');
    expect(releaseRefused('syncing')).toContain('Press Release again in a moment');
  });

  it('connects to AWS first, when the code is kept there', () => {
    expect(releaseRefused('not_connected')).toContain('sign in to AWS');
    expect(releaseRefused('not_connected')).toContain('press Sign in complete, continue.');
  });
});

describe('one change released at a time', () => {
  it('says another is going live, and when it was taken', () => {
    expect(releaseRefused('release_deploying')).toContain('Press Release again once it is live');
    expect(releaseFailure('clean_code', 'release_taken')).toContain('released in place of yours');
  });

  it('says what a change would do to the database that is live', () => {
    for (const status of ['migration_changed', 'migration_missing', 'migration_out_of_order', 'migration_refused',
      'schema_cleaned_too_soon', 'schema_not_checked']) {
      expect(releaseFailure('clean_code', status)).toContain('database');
      expect(releaseFailure('going_live', status)).toContain('database');
    }
    // Checked again at going live only for what is read fresh, the database that is live
    for (const status of ['migration_changed', 'migration_missing', 'migration_out_of_order', 'schema_not_checked']) {
      expect(releaseFailure('going_live', status)).toContain('so it was not put live');
    }
    expect(releaseFailure('clean_code', 'schema_cleaned_too_soon')).toContain('still uses');
  });

  it('says the same once checked again after the security stage and final review', () => {
    for (const stage of ['security', 'review']) {
      expect(releaseFailure(stage, 'store_shape_changed')).toContain('reading what it already keeps');
      expect(releaseFailure(stage, 'migration_changed')).toContain('database');
      expect(releaseFailure(stage, 'store_shape_changed')).toContain('made again cleanly with its fixes');
    }
  });
});

describe('trying again', () => {
  it('never says going live failed when trying again', () => {
    expect(attemptWords('going_live', 2)).toBe('Putting it live again, try 2 of 3.');
    expect(attemptWords('tests', 2)).toContain('did not pass');
  });

  it('says why a stage is done again', () => {
    expect(againWords('tests', 'checking_again', null, 1)).toContain('in case it was only a one-off problem');
    expect(againWords('tests', 'check', 'check_failed', 2)).toContain('your AI is finding out why and fixing it');
    expect(againWords('clean_code', 'check', 'quality_failed', 3)).toContain('rules for good code');
    expect(againWords('security', null, 'not_attacked', 2)).toContain('missed some parts of your application');
    expect(againWords('clean_code', null, 'no_summary', 2))
      .toBe('Making your change again cleanly did not say what changed. So your AI is trying again. Try 2 of 3.');
    // In an earlier stage's words when kept from it, or the AI's own reason
    expect(againWords('security', null, 'store_shape_changed', 2)).toContain('what it already keeps');
    expect(againWords('tests', null, 'too_many_steps', 3)).toBe('Your AI did not finish that try, so it is trying again. Try 3 of 3.');
  });

  it('says a security problem is being fixed, in the same try or the next', () => {
    expect(againWords('security', null, 'not_fixed', 1)).toMatch(/so your AI is fixing it\.$/);
    expect(againWords('security', null, 'not_fixed', 2)).toContain('Try 2 of 3.');
  });

  it('says Office Assistant runs the tests itself, only for its own run', () => {
    expect(OWN_CHECK).toContain('Office Assistant is now running the tests itself');
    expect(isOwnCheck('checking', { run: '2', state: 'running' }, '1')).toBe(true);
    // The AI's run, read a moment late, or its own ended
    expect(isOwnCheck('checking', { run: '1', state: 'running' }, '1')).toBe(false);
    expect(isOwnCheck('checking', { run: '2', state: 'passed' }, '1')).toBe(false);
    expect(isOwnCheck('check', { run: '2', state: 'running' }, '1')).toBe(false);
    expect(isOwnCheck('checking', { run: null, state: null }, null)).toBe(false);
    expect(isOwnCheck('checking', null, null)).toBe(false);
  });

  it('says nothing the first time, while waiting for the AI, or going live', () => {
    expect(againWords('tests', 'checking', null, 1)).toBeNull();
    expect(againWords('tests', null, 'busy', 2)).toBeNull();
    expect(againWords('security', null, 'silent', 2)).toBeNull();
    expect(againWords('going_live', null, 'deploy_failed', 2)).toBeNull();
  });
});

describe("the release's bar", () => {
  it('fills a quarter for each stage done', () => {
    expect(releaseFilled('tests', 0)).toBeCloseTo(0.5);
    expect(releaseFilled('clean_code', 0)).toBeCloseTo(25.5);
    expect(releaseFilled('review', 0)).toBe(50);
    expect(releaseFilled('security', 0)).toBeCloseTo(50.5);
    expect(releaseFilled('going_live', 0)).toBeCloseTo(75.5);
  });

  it('moves on slowly through its quarter, never reaching the next', () => {
    const minute = releaseFilled('tests', 60);
    const tenMinutes = releaseFilled('tests', 600);
    expect(minute).toBeGreaterThan(0.5);
    expect(tenMinutes).toBeGreaterThan(minute);
    expect(releaseFilled('tests', 100_000)).toBeCloseTo(23.75);
  });

  it('fills going live by the parts AWS has made', () => {
    expect(releaseFilled('going_live', 0, { done: 2, of: 4 })).toBeCloseTo(87.5);
    expect(releaseFilled('going_live', 0, { done: 4, of: 4 })).toBeCloseTo(98.75);
  });

  it('is empty with no stage', () => {
    expect(releaseFilled(null, 30)).toBe(0);
    expect(releaseFilled('ready', 30)).toBe(0);
  });
});

describe('example files', () => {
  it('says why a file was not given, by its fixed status', () => {
    expect(exampleFailure('prices.xlsx', 'too_large')).toBe(
      'prices.xlsx: That file is larger than 10 MB, so it can not be given. Give a smaller one, or only part of it.'
    );
    expect(exampleFailure('form.pdf', 'not_prototyping')).toContain('before you release it');
    expect(exampleFailure('form.pdf', 'something new')).toBe('form.pdf: That file could not be given. Try again.');
    expect(exampleFailure('form.pdf', undefined)).toBe('form.pdf: That file could not be given. Try again.');
  });

  it('gives sizes in plain words', () => {
    expect(fileSize(512)).toBe('512 bytes');
    expect(fileSize(20 * 1024)).toBe('20 KB');
    expect(fileSize(3.25 * 1024 * 1024)).toBe('3.3 MB');
  });

  it('shows the person gave the files', () => {
    expect(gaveWords(['prices.xlsx'])).toBe('I gave you the file prices.xlsx.');
    expect(gaveWords(['a.csv', 'b.pdf', 'c.txt'])).toBe('I gave you the files a.csv, b.pdf and c.txt.');
  });

  it("says the files given with the next change's first request", () => {
    expect(withFiles('Show our prices', ['prices.xlsx'])).toBe('Show our prices. I gave you the file prices.xlsx.');
    expect(withFiles('Can you show our prices?', ['a.csv', 'b.pdf'])).toBe(
      'Can you show our prices? I gave you the files a.csv and b.pdf.');
    expect(withFiles('Show our prices', [])).toBe('Show our prices');
  });
});

describe('secretRefused', () => {
  it('says why in plain words, never quoting what was given', () => {
    expect(secretRefused('not_valid', 'That is not the key file')).toBe(
      'That is not the key file. Check it, then press Save again.');
    expect(secretRefused('not_connected', null)).toContain('sign in ended');
    expect(secretRefused('anything', null)).toBe('It could not be saved. Press Save to try again.');
  });
});

describe('administratorRefused', () => {
  it('says why in plain words, never quoting what was typed', () => {
    expect(administratorRefused('not_valid', 'Password: Use at least 12 characters')).toBe(
      'Password: Use at least 12 characters. Check it, then press Add again.');
    expect(administratorRefused('not_signed_in')).toContain('Sign in there, then press Add me again');
    expect(administratorRefused('anything')).toBe('The administrator could not be added. Try again.');
  });

  it('says who is releasing another change, when, and how far it got', () => {
    const words = heldWords({ person: 'Sam Smith', started: '2026-12-24T10:30:00+11:00', stage: 'review' });
    expect(words).toMatch(/^It was started by Sam Smith on .+\. It is in final review\.$/);
    expect(heldWords({ you: true, person: 'Me', started: null, stage: 'going_live' }))
      .toBe('It was started by you, on this computer or another. It is going live.');
    expect(heldWords({})).toBe('');
    expect(heldWords({ started: 'not a time', stage: 'unknown' })).toBe('');
  });

  it('gives a status met only at an earlier stage that stage\'s words', () => {
    expect(releaseFailure('going_live', 'migration_refused'))
      .toContain('Your change would set up your database in a way AWS does not allow.');
    expect(releaseFailure('going_live', 'not_a_status')).toContain('could not be made ready to go live');
  });
});

describe('Release', () => {
  const ready = { stage: 'prototyping', turn: false, releasing: false, running: true, waiting: null };

  it('may be pressed once the change is tried and running, with nothing under way', () => {
    expect(canRelease(ready)).toBe(true);
    expect(canRelease({ ...ready, stage: 'gathering' })).toBe(false);
    expect(canRelease({ ...ready, turn: true })).toBe(false);
    expect(canRelease({ ...ready, releasing: true })).toBe(false);
    expect(canRelease({ ...ready, running: false })).toBe(false);
  });

  // So refused.syncing and refused.removing_from_aws never reach the person
  it('waits while the project changes by itself, saying why', () => {
    expect(canRelease({ ...ready, waiting: 'taking_in' })).toBe(false);
    expect(canRelease({ ...ready, waiting: 'removing_from_aws' })).toBe(false);
    expect(releaseWaiting('taking_in')).toBe('Taking in what went live…');
    expect(releaseWaiting('removing_from_aws')).toBe('Removing your application from AWS…');
    expect(releaseWaiting(null)).toBeNull();
  });
});

describe("Office Assistant's own fault", () => {
  it('pauses saying it is not the change, to try again', () => {
    expect(releasePaused('officeassistant_fault')).toContain('This is a fault in Office Assistant, not your change.');
    expect(carryOnWords('officeassistant_fault')).toBe('Try again');
  });

  it('says to start Office Assistant again once a newer one is out, else to try later', () => {
    expect(faultWords('newer')).toContain('Start Office Assistant again');
    expect(faultWords('current')).toBe('No fix is out yet. Try again later, or start Office Assistant again.');
    expect(faultWords('not_known')).toBe(faultWords('current'));
    expect(faultWords(null)).toBe(faultWords('current'));
  });
});
