import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import {
  AdministratorRefused,
  addAdministrator,
  fetchAdministratorWays,
  fetchLive,
  openAdministratorSignIn,
  type AdministratorWay,
  chooseDomain,
  chooseRegion,
  connectAws,
  DomainRefused,
  type DomainChoiceKind,
  type DomainChosen,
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
// greyed while it waits for the person, and which carries on by itself. Where
// Release was pressed first, nothing has started, so the person continues it
// here, once AWS says they are signed in.
export function ConnectAws({ onContinue, canContinue = true }: { onContinue?: () => void; canContinue?: boolean }) {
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
      {onContinue && (
        <button
          type="button"
          className="go"
          disabled={aws?.state !== 'connected' || !canContinue}
          onClick={onContinue}
          title={aws?.state === 'connected' ? 'Carry on with your release.' : 'Carry on once you have signed in to AWS.'}
        >
          Sign in complete, continue
        </button>
      )}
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
// for its first administrator, by the ways the application has, and Add an
// administrator offers the same at any time. What is typed is never seen by the AI.
export function Administrators({ first }: { first: boolean }) {
  const { data } = useQuery({ queryKey: ['administrator-ways'], queryFn: fetchAdministratorWays });
  const [added, setAdded] = useState<string | null>(null);
  if (!data) {
    return (
      <div className="release-state administrators">
        <p className="detail">Reading how your application signs people in…</p>
        <div className="progress-track" role="progressbar" aria-label="Reading how your application signs people in">
          <div className="progress-fill" />
        </div>
      </div>
    );
  }
  if (data.status !== 'read') {
    return (
      <div className="release-state administrators">
        <p className="detail problem">{administratorRefused(data.status)}</p>
      </div>
    );
  }
  if (data.ways.length === 0) {
    return (
      <div className="release-state administrators">
        <p className="detail">
          Your application has no way of signing in yet, so an administrator can be added once it has one.
        </p>
      </div>
    );
  }
  return (
    <div className="release-state administrators">
      <p className="detail">
        {first
          ? 'Your application has sign in. Add its first administrator, who looks after it, in one of the ways it signs people in.'
          : 'Add an administrator of your application, in one of the ways it signs people in.'}
      </p>
      {added && <p className="detail">{added}</p>}
      {data.ways.map((way) =>
        !way.signIn && way.fields.length === 0 ? (
          // Signing in through a provider needs the application's address
          <p key={way.id} className="detail">
            {way.label} can be used once your application is at its address.
          </p>
        ) : way.signIn ? (
          <SignInAdministrator key={way.id} way={way} onAdded={() => setAdded(`An administrator signing in with ${way.label} was added.`)} />
        ) : (
          <TypedAdministrator key={way.id} way={way} onAdded={() => setAdded('The administrator was added.')} />
        )
      )}
    </div>
  );
}

// The label of typing a secret again: its name, without the rule after a
// comma, as in "Password, at least 12 characters"
export function againLabel(label: string): string {
  return `${label.split(',')[0].trim()} again`;
}

// A way made from fields typed here, such as a user name and password, each
// secret typed twice so a slip is caught
function TypedAdministrator({ way, onAdded }: { way: AdministratorWay; onAdded: () => void }) {
  const queryClient = useQueryClient();
  const [answers, setAnswers] = useState<Record<string, string>>({});
  const [again, setAgain] = useState<Record<string, string>>({});
  const [problem, setProblem] = useState<string | null>(null);
  const add = useMutation({
    mutationFn: () => addAdministrator(way.id, answers),
    onSuccess: () => {
      setAnswers({});
      setAgain({});
      setProblem(null);
      onAdded();
      void queryClient.invalidateQueries({ queryKey: ['live'] });
    },
    onError: (error) =>
      setProblem(error instanceof AdministratorRefused ? administratorRefused(error.reason, error.said) : administratorRefused(null))
  });
  const submit = () => {
    if (way.fields.some((field) => field.secret && (answers[field.name] ?? '') !== (again[field.name] ?? ''))) {
      setProblem('The passwords differ. Type them again.');
      return;
    }
    setProblem(null);
    add.mutate();
  };
  return (
    <form
      className="first-administrator"
      aria-label={way.label}
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <p className="detail">{way.label}. Only you see what you type.</p>
      {way.fields.map((field) => (
        <span key={field.name} className="administrator-field">
          <label>
            {field.label}{' '}
            <input
              type={field.secret ? 'password' : 'text'}
              value={answers[field.name] ?? ''}
              onChange={(event) => setAnswers({ ...answers, [field.name]: event.target.value })}
              autoComplete={field.secret ? 'new-password' : 'off'}
            />
          </label>
          {field.secret && (
            <label>
              {againLabel(field.label)}{' '}
              <input
                type="password"
                value={again[field.name] ?? ''}
                onChange={(event) => setAgain({ ...again, [field.name]: event.target.value })}
                autoComplete="new-password"
              />
            </label>
          )}
        </span>
      ))}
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

// A way signing in through a provider, such as Google: the person signs in to
// their live application in the web window, and is then made its administrator
function SignInAdministrator({ way, onAdded }: { way: AdministratorWay; onAdded: () => void }) {
  const queryClient = useQueryClient();
  const [opened, setOpened] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  const failed = (error: unknown) =>
    setProblem(error instanceof AdministratorRefused ? administratorRefused(error.reason, error.said) : administratorRefused(null));
  const open = useMutation({
    mutationFn: () => openAdministratorSignIn(way.id),
    onSuccess: () => {
      setOpened(true);
      setProblem(null);
    },
    onError: failed
  });
  const add = useMutation({
    mutationFn: () => addAdministrator(way.id, {}),
    onSuccess: () => {
      setOpened(false);
      setProblem(null);
      onAdded();
      void queryClient.invalidateQueries({ queryKey: ['live'] });
    },
    onError: failed
  });
  return (
    <div className="first-administrator" role="group" aria-label={way.label}>
      <button type="button" disabled={open.isPending || add.isPending} onClick={() => open.mutate()}>
        Sign in with {way.label}
      </button>
      {opened && (
        <>
          <p className="detail">
            Sign in to your application with {way.label} in the web window, as you will as its administrator. Then press Add me.
          </p>
          <button type="button" disabled={add.isPending} onClick={() => add.mutate()}>
            Add me
          </button>
        </>
      )}
      {add.isPending && (
        <>
          <p className="detail">Adding you as an administrator of your live application…</p>
          <div className="progress-track" role="progressbar" aria-label="Adding your administrator">
            <div className="progress-fill" />
          </div>
        </>
      )}
      {problem && <p className="detail problem">{problem}</p>}
    </div>
  );
}

// How often a domain the person brings is checked for its name servers
const NAME_SERVERS_CHECK_MS = 60_000;

// The words for a domain that could not be chosen
export function domainRefused(reason: string | null): string {
  switch (reason) {
    case 'not_valid':
      return 'Give a domain name such as bloom-shop.com, without https:// or anything after it.';
    case 'not_connected':
      return 'Your AWS sign in ended. Sign in to AWS again, then try again.';
    case 'not_needed':
      return 'Your release is not waiting for a domain now.';
    default:
      return 'That could not be done. Try again.';
  }
}

// Going live paused at the first release for the person to choose where their
// application is found: a domain bought through AWS, one they have, or the
// address AWS gives
export function DomainChoice() {
  // Already live, so it was asked again, and may be kept as it is
  const live = useQuery({ queryKey: ['live'], queryFn: fetchLive }).data;
  const [kind, setKind] = useState<DomainChoiceKind | null>(null);
  const [domain, setDomain] = useState('');
  const [chosen, setChosen] = useState<DomainChosen | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const choose = useMutation({
    mutationFn: (given: { kind: DomainChoiceKind; domain: string }) => chooseDomain(given.kind, given.domain),
    onSuccess: (answer) => {
      setChosen(answer);
      setProblem(null);
    },
    onError: (error) => setProblem(domainRefused(error instanceof DomainRefused ? error.reason : null))
  });

  // A domain brought is checked again by itself, until its name servers are set
  const waiting = chosen?.status === 'name_servers';
  useEffect(() => {
    if (!waiting || kind === null) {
      return undefined;
    }
    const timer = setInterval(() => choose.mutate({ kind, domain }), NAME_SERVERS_CHECK_MS);
    return () => clearInterval(timer);
  }, [waiting, kind, domain]);

  const pick = (next: DomainChoiceKind) => {
    setKind(next);
    setChosen(null);
    setProblem(null);
    if (next === 'none' || next === 'keep') {
      choose.mutate({ kind: next, domain: '' });
    }
  };
  if (chosen?.status === 'ready' || chosen?.status === 'cloudfront') {
    return (
      <div className="domain-choice">
        <p className="detail domain-chosen">
          {chosen.status === 'ready'
            ? `Your application will be found at ${chosen.address}. Press Continue release.`
            : 'Your application will be found at the address AWS gives. Press Continue release.'}
        </p>
      </div>
    );
  }
  return (
    <div className="domain-choice">
      <div className="ai-options">
        {live?.address && (
          <button type="button" aria-pressed={kind === 'keep'} onClick={() => pick('keep')}>
            Keep {new URL(live.address).host}
          </button>
        )}
        <button type="button" aria-pressed={kind === 'buy'} onClick={() => pick('buy')}>Buy a domain through AWS</button>
        <button type="button" aria-pressed={kind === 'bring'} onClick={() => pick('bring')}>Use a domain I have</button>
        <button type="button" aria-pressed={kind === 'none'} onClick={() => pick('none')}>
          {live?.address ? 'Use the address AWS gives' : 'Keep the address AWS gives'}
        </button>
      </div>
      <p className="detail domain-costs">
        A domain bought through AWS costs a yearly fee, which AWS shows before you buy it. For a domain bought
        through AWS or one you have, keeping its records in AWS costs up to 50 US cents a month. The address AWS gives
        costs nothing, and you can change to your own domain later.
      </p>
      {(kind === 'buy' || kind === 'bring') && (
        <form
          className="domain-field"
          onSubmit={(event) => {
            event.preventDefault();
            choose.mutate({ kind, domain });
          }}
        >
          <label>
            Domain name{' '}
            <input
              type="text"
              value={domain}
              placeholder="bloom-shop.com"
              onChange={(event) => {
                setDomain(event.target.value);
                setChosen(null);
              }}
              autoComplete="off"
            />
          </label>
          <button type="submit" disabled={choose.isPending || domain.trim() === ''}>
            {chosen?.status === 'not_bought' ? 'Check again' : 'Use it'}
          </button>
        </form>
      )}
      {chosen?.status === 'not_bought' && (
        <p className="detail">
          {chosen.domain} is not bought yet. Buy it in the web window that has opened, where AWS shows what it costs each
          year. Once bought, press Check again.
        </p>
      )}
      {waiting && (
        <>
          <p className="detail">
            Where you bought {chosen?.domain}, set its name servers to these four. It can take a few hours to take
            effect. Office Assistant checks by itself, so you can leave this open.
          </p>
          <ul className="name-servers">
            {chosen?.nameServers.map((server) => <li key={server}>{server}</li>)}
          </ul>
          <div className="progress-track" role="progressbar" aria-label="Waiting for the name servers">
            <div className="progress-fill" />
          </div>
        </>
      )}
      {choose.isPending && !waiting && (
        <>
          <p className="detail">Checking your domain in your AWS account…</p>
          <div className="progress-track" role="progressbar" aria-label="Checking your domain">
            <div className="progress-fill" />
          </div>
        </>
      )}
      {problem && <p className="detail problem">{problem}</p>}
    </div>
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
