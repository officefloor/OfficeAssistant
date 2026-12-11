import { describe, expect, it } from 'vitest';
import { carryOnWords, liveLink, partsMade, releasePaused, showsAwsSetup } from './failures';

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

  it('asks to approve the release pipeline, saying what it costs and may do', () => {
    const words = releasePaused('approve_pipeline');
    expect(words).toContain('one or two US cents');
    expect(words).toContain("only make and change your application's own parts");
    expect(carryOnWords('approve_pipeline')).toBe('Approve and go live');
    expect(carryOnWords('upgrade_pipeline')).toBe('Upgrade and go live');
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
    expect(partsMade({ done: 5, of: 12 })).toBe(' 5 of 12 parts done.');
    expect(partsMade({ done: 0, of: 4 })).toBe(' 0 of 4 parts done.');
  });

  it('says nothing when none are told', () => {
    expect(partsMade(null)).toBe('');
    expect(partsMade(undefined)).toBe('');
    expect(partsMade({ done: 0, of: 0 })).toBe('');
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
