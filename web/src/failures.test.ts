import { describe, expect, it } from 'vitest';
import { carryOnWords, releasePaused, showsAwsSetup } from './failures';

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

  it('carries on otherwise', () => {
    expect(carryOnWords('busy')).toBe('Carry on');
    expect(carryOnWords(null)).toBe('Carry on');
  });
});
