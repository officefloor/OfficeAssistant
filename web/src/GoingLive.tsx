import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import {
  AdministratorRefused,
  addAdministrator,
  chooseRegion,
  connectAws,
  fetchAws,
  fetchSecrets,
  makeAwsAdministrator,
  provideSecret,
  SecretRefused,
  type Release,
  type SecretNeed
} from './api';
import { awsAdministratorRefused, awsSignInAs, awsWords } from './aws';
import { administratorRefused, needsAws, secretRefused, AWS_SETUP_VIDEO } from './failures';
import { regionName, suggestRegion } from './regions';

// While going live waits for AWS, or Release was pressed before signing in, its
// sign in is already open. This only opens it again, should the person have
// closed it. Signed in as the account's root user, the person makes their
// administrator here. It is shown in the release's progress, whose bar is
// greyed while it waits for the person, or below why Release did not start.
export function ConnectAws() {
  const queryClient = useQueryClient();
  const aws = useQuery({ queryKey: ['aws'], queryFn: fetchAws, refetchInterval: 3000 }).data;
  const connect = useMutation({
    mutationFn: connectAws,
    onSettled: () => void queryClient.invalidateQueries({ queryKey: ['aws'] })
  });
  if (aws?.state === 'root') {
    return <AwsAdministrator />;
  }
  return (
    <div className="connect-aws">
      {aws && awsSignInAs(aws) && <p className="detail">{awsSignInAs(aws)}</p>}
      {aws?.state === 'failed' && <p className="detail">AWS was not connected.</p>}
      <button type="button" className="secondary" disabled={connect.isPending} onClick={() => connect.mutate()}>
        Open AWS's sign in again
      </button>
    </div>
  );
}

// Signed in as the account's root user, AWS lets no tool take a role, so
// OfficeAssistant makes the person an administrator with the user name and
// password they choose, typed here, never seen by the AI. Then they connect
// again as it.
export function AwsAdministrator() {
  const queryClient = useQueryClient();
  const aws = useQuery({ queryKey: ['aws'], queryFn: fetchAws, refetchInterval: 3000 }).data;
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const make = useMutation({
    mutationFn: () => makeAwsAdministrator(username.trim(), password),
    onSuccess: (status) => {
      if (status === 'made') {
        setPassword('');
        setAgain('');
      } else {
        setProblem(awsAdministratorRefused(status));
      }
      void queryClient.invalidateQueries({ queryKey: ['aws'] });
    },
    onError: () => setProblem(awsAdministratorRefused('failed'))
  });
  if (aws?.administrator) {
    // Signed in as the owner again, after the administrator was made
    return <p className="detail problem">{awsWords(aws)}</p>;
  }
  const submit = () => {
    if (password !== again) {
      setProblem('The passwords differ. Type them again.');
      return;
    }
    setProblem(null);
    make.mutate();
  };
  return (
    <form
      className="aws-administrator"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      {aws && <p className="detail">{awsWords(aws)}</p>}
      <p className="detail">Only you see them. Keep the password somewhere safe, such as a password manager.</p>
      <label>
        User name <input value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="off" />
      </label>
      <label>
        Password{' '}
        <input type="password" value={password} onChange={(event) => setPassword(event.target.value)} autoComplete="new-password" />
      </label>
      <label>
        Password again{' '}
        <input type="password" value={again} onChange={(event) => setAgain(event.target.value)} autoComplete="new-password" />
      </label>
      <button type="submit" disabled={make.isPending}>
        Make my administrator
      </button>
      {make.isPending && (
        <>
          <p className="detail">Making your administrator in your AWS account…</p>
          <div className="progress-track" role="progressbar" aria-label="Making your administrator">
            <div className="progress-fill" />
          </div>
        </>
      )}
      {problem && <p className="detail problem">{problem}</p>}
    </form>
  );
}

// Going live waits for the person to connect to AWS. The first time, where in
// the world the application runs is set from the computer's time zone, as a
// business's customers are usually near it, so nothing more is asked.
export function GoingLive({ release }: { release: Release }) {
  const queryClient = useQueryClient();
  const region = suggestRegion(Intl.DateTimeFormat().resolvedOptions().timeZone);
  const choose = useMutation({
    mutationFn: () => chooseRegion(region),
    onSettled: () => void queryClient.invalidateQueries({ queryKey: ['release'] })
  });
  const needsRegion = release.status === 'no_region';
  useEffect(() => {
    if (needsRegion && choose.isIdle) {
      choose.mutate();
    }
  }, [needsRegion, choose.isIdle]);
  return (
    <div className="release-state going-live">
      <p className="detail">Your change passed its security check, and is ready to go live.</p>
      {needsRegion ? (
        <>
          <p className="detail">{`Setting your application to run in ${regionName(region)}, nearest you…`}</p>
          {choose.isError ? (
            <button type="button" className="go" onClick={() => choose.mutate()}>
              Try again
            </button>
          ) : (
            <div className="progress-track" role="progressbar" aria-label="Setting where your application runs">
              <div className="progress-fill" />
            </div>
          )}
        </>
      ) : (
        <>
          <p className="detail">{needsAws(release.status)}</p>
          {AWS_SETUP_VIDEO && (
            <p className="detail">
              <a className="link-button" href={AWS_SETUP_VIDEO} target="_blank" rel="noreferrer">Watch how to set up AWS</a>
            </p>
          )}
          <ConnectAws />
        </>
      )}
    </div>
  );
}

// Once live, an application with sign in and no administrator asks the person
// for its first administrator. Typed here, never seen by the AI.
export function FirstAdministrator() {
  const queryClient = useQueryClient();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const add = useMutation({
    mutationFn: () => addAdministrator(username.trim(), password),
    onSuccess: () => {
      setPassword('');
      setAgain('');
      void queryClient.invalidateQueries({ queryKey: ['live'] });
    },
    onError: (error) => setProblem(administratorRefused(error instanceof AdministratorRefused ? error.reason : null))
  });
  const submit = () => {
    if (password !== again) {
      setProblem('The passwords differ. Type them again.');
      return;
    }
    setProblem(null);
    add.mutate();
  };
  return (
    <form
      className="release-state first-administrator"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <p className="detail">
        Your application has sign in. Choose the user name and password of its first administrator, who looks after
        it. Only you see them.
      </p>
      <label>
        User name <input value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="off" />
      </label>
      <label>
        Password{' '}
        <input type="password" value={password} onChange={(event) => setPassword(event.target.value)} autoComplete="new-password" />
      </label>
      <label>
        Password again{' '}
        <input type="password" value={again} onChange={(event) => setAgain(event.target.value)} autoComplete="new-password" />
      </label>
      <button type="submit" disabled={add.isPending}>
        Add
      </button>
      {add.isPending && (
        <>
          <p className="detail">Adding your administrator to your live application…</p>
          <div className="progress-track" role="progressbar" aria-label="Adding your administrator">
            <div className="progress-fill" />
          </div>
        </>
      )}
      {problem && <p className="detail problem">{problem}</p>}
    </form>
  );
}

// Going live paused for each service outside AWS to be set up: the person
// types each secret, or gives each file, here, saved straight to their AWS
// account, never seen by the AI
export function ServicesSetUp() {
  const { data: needs } = useQuery({ queryKey: ['secrets'], queryFn: fetchSecrets });
  if (!needs) {
    return null;
  }
  if (needs.length === 0) {
    return <p className="detail">Everything is set up. Press Continue release.</p>;
  }
  return (
    <div className="services-set-up">
      {needs.map((need) => (
        <SecretField key={`${need.component}.${need.id}`} need={need} />
      ))}
    </div>
  );
}

function SecretField({ need }: { need: SecretNeed }) {
  const queryClient = useQueryClient();
  const [secret, setSecret] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const save = useMutation({
    mutationFn: () => provideSecret(need, need.kind === 'file' ? { file: file ?? undefined } : { secret }),
    onSuccess: () => {
      setSecret('');
      setFile(null);
      setProblem(null);
      void queryClient.invalidateQueries({ queryKey: ['secrets'] });
    },
    onError: (error) =>
      setProblem(error instanceof SecretRefused ? secretRefused(error.reason, error.said) : secretRefused(null, null))
  });
  return (
    <form
      className="secret-field"
      onSubmit={(event) => {
        event.preventDefault();
        save.mutate();
      }}
    >
      <label>
        {need.description}{' '}
        {need.kind === 'file' ? (
          <input type="file" onChange={(event) => setFile(event.target.files?.[0] ?? null)} />
        ) : (
          <input type="password" value={secret} onChange={(event) => setSecret(event.target.value)} autoComplete="off" />
        )}
      </label>
      <button type="submit" disabled={save.isPending || (need.kind === 'file' ? !file : secret.trim() === '')}>
        Save
      </button>
      {save.isPending && (
        <>
          <p className="detail">Saving it to your AWS account…</p>
          <div className="progress-track" role="progressbar" aria-label="Saving it to your AWS account">
            <div className="progress-fill" />
          </div>
        </>
      )}
      {problem && <p className="detail problem">{problem}</p>}
    </form>
  );
}
