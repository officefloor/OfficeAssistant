import { describe, expect, it } from 'vitest';
import {
  attemptWords,
  carryOnWords,
  liveLink,
  partsFilled,
  partsMade,
  pipelineStep,
  releaseFailure,
  releasePaused,
  releaseRefused,
  showsAwsSetup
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
    expect(releasePaused('operations_newer')).toContain('Start OfficeAssistant again');
    expect(carryOnWords('operations_newer')).toBe('Carry on');
  });

  it('carries on otherwise', () => {
    expect(carryOnWords('busy')).toBe('Carry on');
    expect(carryOnWords(null)).toBe('Carry on');
  });
});

describe('the parts AWS is making', () => {
  it('says how many are done, so a long wait is seen moving on', () => {
    expect(partsMade({ done: 5, of: 12 })).toBe('5 of 12 parts made');
    expect(partsMade({ done: 0, of: 4 })).toBe('0 of 4 parts made');
  });

  it('says nothing when none are told', () => {
    expect(partsMade(null)).toBe('');
    expect(partsMade(undefined)).toBe('');
    expect(partsMade({ done: 0, of: 0 })).toBe('');
  });

  it('fills the progress bar for the parts made', () => {
    expect(partsFilled({ done: 13, of: 13 })).toBe(100);
    expect(partsFilled({ done: 1, of: 4 })).toBe(25);
    expect(partsFilled({ done: 0, of: 13 })).toBe(3);
    expect(partsFilled(null)).toBeNull();
    expect(partsFilled({ done: 0, of: 0 })).toBeNull();
  });
});

describe('the release pipeline in AWS', () => {
  it('tells each step, with those done before it', () => {
    expect(pipelineStep('deploy_starting')).toEqual({ done: 0, of: 3, words: 'Step 1 of 3: AWS is starting the release pipeline' });
    expect(pipelineStep('deploy_version')?.done).toBe(1);
    expect(pipelineStep('deploy_application')).toEqual({ done: 2, of: 3, words: 'Step 3 of 3: AWS is putting your application live' });
  });

  it('says nothing when the pipeline is not running', () => {
    expect(pipelineStep('setting_up')).toBeNull();
    expect(pipelineStep(null)).toBeNull();
  });

  it('never says going live failed when trying again', () => {
    expect(attemptWords('going_live', 2)).toBe('Putting it live again, try 2 of 3.');
    expect(attemptWords('tests', 2)).toContain('did not pass');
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
  });
});

describe('one change released at a time', () => {
  it('says another is going live, and when it was taken', () => {
    expect(releaseRefused('release_deploying')).toContain('Press Release again once it is live');
    expect(releaseFailure('clean_code', 'release_taken')).toContain('released in place of yours');
  });
});
