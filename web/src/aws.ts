import type { AwsConnection } from './api';

// The account as AWS shows it, in groups of four, such as 1234-5678-9012
export function awsAccount(account: string | null): string {
  return account && /^\d{12}$/.test(account) ? `${account.slice(0, 4)}-${account.slice(4, 8)}-${account.slice(8)}` : '';
}

// Who signed in, in plain words: the account's owner or a user's name
export function awsWho(principal: string | null): string {
  if (!principal) {
    return '';
  }
  const resource = principal.split(':').slice(5).join(':');
  if (resource === 'root') {
    return 'as the account owner';
  }
  const name = resource.split('/').pop();
  return name ? `as ${name}` : '';
}

// Where to sign in as the administrator made from the root sign in, while connecting again
export function awsSignInAs(aws: AwsConnection): string {
  if (!aws.administrator || aws.state === 'connected' || aws.state === 'root') {
    return '';
  }
  const account = awsAccount(aws.administrator.account);
  return `Your administrator is made. In the web window, choose to sign in as an IAM user, `
    + (account ? `with account ${account}, ` : '')
    + `user name ${aws.administrator.username} and the password you chose.`;
}

// Why the administrator was not made, by its fixed status
const ADMINISTRATOR: Record<string, string> = {
  exists: 'Your account already has a user of that name. Choose another user name.',
  weak_password: "AWS refused that password, as your account's password rules ask for more. "
    + 'Choose a longer one, mixing capital and small letters, numbers and symbols.',
  invalid_name: 'Choose a user name of letters and numbers, up to 64, which may also hold + = , . @ _ and -.',
  not_root: 'You are no longer signed in as the account owner, so there is nothing to make.',
  not_connected: 'Your AWS sign in ended. Connect to AWS again, as the account owner, to carry on.'
};

export function awsAdministratorRefused(status: string): string {
  return Object.hasOwn(ADMINISTRATOR, status)
    ? ADMINISTRATOR[status]
    : 'Your administrator could not be made. Press Make my administrator to try again.';
}

// What the menu says of the connection, by its fixed state and reason
export function awsWords(aws: AwsConnection): string {
  switch (aws.state) {
    case 'connecting':
      return 'Carry on in the web window, where AWS asks you to sign in. Your AI only sees it, to help you.';
    case 'connected':
      return `Connected to account ${awsAccount(aws.account)} ${awsWho(aws.principal)}.`.replace(' .', '.');
    case 'root':
      return aws.administrator
        ? `You signed in as the account owner again. Disconnect, then connect as ${aws.administrator.username}, `
          + 'choosing to sign in as an IAM user.'
        : `You signed in to account ${awsAccount(aws.account)} as its owner. AWS lets tools do nothing as the owner, `
          + 'to keep your account safe. So choose a user name and password for yourself, and Office Assistant makes '
          + 'you an administrator of your account. Then you sign in as that user.';
    case 'ended':
      return 'Your connection to AWS ended, as it does after a while to keep your account safe. Connect again to carry on.';
    case 'failed':
      switch (aws.reason) {
        case 'cancelled':
          return 'AWS was not connected, as the sign in was cancelled. Connect to try again.';
        case 'no_permission':
          return 'That sign in is not allowed to connect tools to AWS. Sign in as an administrator of the account, or ask whoever looks after the account to allow it.';
        default:
          return 'AWS could not be connected. Check you are online, then connect to try again.';
      }
    default:
      return 'Connect to AWS, where your application will run for everyone to use.';
  }
}
