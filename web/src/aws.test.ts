import { describe, expect, it } from 'vitest';
import { awsAccount, awsWho, awsWords } from './aws';

const view = (state: string, reason: string | null = null) => ({
  state,
  reason,
  account: state === 'connected' || state === 'ended' ? '123456789012' : null,
  principal: state === 'connected' || state === 'ended' ? 'arn:aws:iam::123456789012:user/alice' : null
});

describe('the AWS connection in the menu', () => {
  it('shows the account as AWS does', () => {
    expect(awsAccount('123456789012')).toBe('1234-5678-9012');
    expect(awsAccount(null)).toBe('');
  });

  it('says who signed in', () => {
    expect(awsWho('arn:aws:iam::123456789012:root')).toBe('as the account owner');
    expect(awsWho('arn:aws:iam::123456789012:user/alice')).toBe('as alice');
    expect(awsWho('arn:aws:sts::123456789012:assumed-role/Admin/alice')).toBe('as alice');
    expect(awsWho(null)).toBe('');
  });

  it('has plain words for every state', () => {
    expect(awsWords(view('not_connected'))).toContain('Connect to AWS');
    expect(awsWords(view('connecting'))).toContain('AWS window');
    expect(awsWords(view('not_connected'))).toContain('create an account');
    expect(awsWords(view('connected'))).toBe('Connected to account 1234-5678-9012 as alice.');
    expect(awsWords(view('ended'))).toContain('Connect again');
    expect(awsWords(view('failed', 'cancelled'))).toContain('cancelled');
    expect(awsWords(view('failed', 'no_permission'))).toContain('account owner');
    expect(awsWords(view('failed', 'failed'))).toContain('could not be connected');
  });
});
