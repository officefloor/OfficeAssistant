import { describe, expect, it } from 'vitest';
import { awsAccount, awsAdministratorRefused, awsSignInAs, awsWho, awsWords } from './aws';

const view = (state: string, reason: string | null = null) => ({
  state,
  reason,
  account: state === 'connected' || state === 'ended' ? '123456789012' : null,
  principal: state === 'connected' || state === 'ended' ? 'arn:aws:iam::123456789012:user/alice' : null,
  administrator: null as { username: string; account: string | null } | null
});

const root = (administrator: { username: string; account: string | null } | null = null) => ({
  state: 'root',
  reason: null,
  account: '123456789012',
  principal: 'arn:aws:iam::123456789012:root',
  administrator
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
    expect(awsWords(view('not_connected'))).toBe('Connect to AWS, where your application will run for everyone to use.');
    expect(awsWords(view('connecting'))).toContain('web window');
    expect(awsWords(view('connected'))).toBe('Connected to account 1234-5678-9012 as alice.');
    expect(awsWords(view('ended'))).toContain('Connect again');
    expect(awsWords(view('failed', 'cancelled'))).toContain('cancelled');
    expect(awsWords(view('failed', 'no_permission'))).toContain('administrator of the account');
    expect(awsWords(view('failed', 'no_permission'))).not.toContain('account owner');
    expect(awsWords(root())).toContain('account 1234-5678-9012 as its owner');
    expect(awsWords(view('failed', 'failed'))).toContain('could not be connected');
  });
});

describe('signing in as root', () => {
  const made = { username: 'alice', account: '123456789012' };

  it('says who to connect again as, once the administrator is made', () => {
    expect(awsSignInAs({ ...view('connecting'), administrator: made })).toBe(
      'Your administrator is made. In the web window, choose to sign in as an IAM user, with account 1234-5678-9012, '
        + 'user name alice and the password you chose.'
    );
    expect(awsSignInAs({ ...view('not_connected'), administrator: made })).toContain('alice');
    expect(awsSignInAs(view('connecting'))).toBe('');
    expect(awsSignInAs({ ...view('connected'), administrator: made })).toBe('');
  });

  it('says to connect as the administrator, when signed in as the owner again', () => {
    expect(awsWords(root(made))).toContain('connect as alice');
  });

  it('says why the administrator was not made', () => {
    expect(awsAdministratorRefused('exists')).toContain('another user name');
    expect(awsAdministratorRefused('weak_password')).toContain('password');
    expect(awsAdministratorRefused('invalid_name')).toContain('letters and numbers');
    expect(awsAdministratorRefused('not_root')).toContain('no longer signed in as the account owner');
    expect(awsAdministratorRefused('not_connected')).toContain('Connect to AWS again');
    expect(awsAdministratorRefused('failed')).toContain('try again');
    expect(awsAdministratorRefused('toString')).toContain('try again');
  });
});
