import { describe, expect, it } from 'vitest';
import { removalFailure, removalPart, removalRefused, REMOVAL_WARNING } from './removal';

const found = [
  { kind: 'stack', name: 'shop', region: 'eu-west-2' },
  { kind: 'repository', name: 'shop', region: 'eu-west-2' },
  { kind: 'bucket', name: 'shop-files' },
  { kind: 'something_new', name: 'shop-thing' }
];

describe('removing from AWS', () => {
  it('warns it is for good, best effort, and to check AWS', () => {
    const warning = REMOVAL_WARNING.join(' ');
    expect(warning).toContain('for good');
    expect(warning).toContain('best effort');
    expect(warning).toContain('Your code is deleted too, both in AWS and on this computer');
    expect(warning).toContain('Check in the AWS console yourself');
  });

  it('says each part in plain words', () => {
    expect(removalPart(found[0])).toBe('Part of your application: shop in eu-west-2');
    expect(removalPart(found[1])).toBe('Your code kept in AWS: shop in eu-west-2');
    expect(removalPart(found[2])).toBe('Files: shop-files');
    expect(removalPart(found[3])).toBe('Something: shop-thing');
  });

  it('says why, by fixed status', () => {
    expect(removalFailure('stack_not_removed')).toContain('could not be removed');
    expect(removalFailure('unknown')).toBe('Your application could not be removed from AWS. Try again.');
    expect(removalFailure(null)).toBe('Your application could not be removed from AWS. Try again.');
    expect(removalRefused('wrong_name')).toBe('Type the name of your application exactly as shown.');
    expect(removalRefused('releasing')).toContain('A release is under way');
    expect(removalRefused('toString')).toBe('That could not be done. Try again.');
  });
});
