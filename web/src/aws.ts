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

// What the menu says of the connection, by its fixed state and reason
export function awsWords(aws: AwsConnection): string {
  switch (aws.state) {
    case 'connecting':
      return 'Carry on in the AWS window. It is apart from the web window, so your AWS sign in stays safe.';
    case 'connected':
      return `Connected to account ${awsAccount(aws.account)} ${awsWho(aws.principal)}.`.replace(' .', '.');
    case 'ended':
      return 'Your connection to AWS ended, as it does after a while to keep your account safe. Connect again to carry on.';
    case 'failed':
      switch (aws.reason) {
        case 'cancelled':
          return 'AWS was not connected, as the sign in was cancelled. Connect to try again.';
        case 'no_permission':
          return 'That sign in is not allowed to connect tools to AWS. Sign in as the account owner, or ask whoever looks after the account to allow it.';
        default:
          return 'AWS could not be connected. Check you are online, then connect to try again.';
      }
    default:
      return 'Connect to AWS, where your applications go live and you see what they cost to run. New to AWS? You can create an account as you connect, with your Google, GitHub, Apple or Amazon login if you like.';
  }
}
