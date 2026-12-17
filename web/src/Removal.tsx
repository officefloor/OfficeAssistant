import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { closeRemoval, confirmRemoval, fetchRemoval, helpRemoval, RemovalRefused } from './api';
import { hasCodeInAws, removalFailure, removalPart, removalParts, removalRefused, REMOVAL_WARNING } from './removal';

function Warning() {
  return (
    <div className="removal-warning" role="alert">
      {REMOVAL_WARNING.map((line) => (
        <p key={line}>{line}</p>
      ))}
    </div>
  );
}

function Progress({ label }: { label: string }) {
  return (
    <>
      <p>{label}</p>
      <div className="progress-track" role="progressbar" aria-label={label}>
        <div className="progress-fill" />
      </div>
    </>
  );
}

function refusedWords(error: unknown): string | null {
  return error === null || error === undefined
    ? null
    : removalRefused(error instanceof RemovalRefused ? error.reason : 'failed');
}

// Removing the application from AWS, as the person pressed Remove from AWS in
// the menu. Shown apart from the menu, so it stays while AWS takes its time
export function Removal() {
  const queryClient = useQueryClient();
  const removal = useQuery({ queryKey: ['removal'], queryFn: fetchRemoval, refetchInterval: 1000 });
  const refresh = () => queryClient.invalidateQueries({ queryKey: ['removal'] });
  const confirm = useMutation({
    mutationFn: ({ name, code }: { name: string; code: boolean }) => confirmRemoval(name, code),
    onSettled: refresh
  });
  const help = useMutation({ mutationFn: helpRemoval, onSettled: refresh });
  const close = useMutation({ mutationFn: closeRemoval, onSettled: refresh });
  const [typed, setTyped] = useState('');
  const [code, setCode] = useState(false);

  if (!removal.isSuccess || removal.data.state === 'idle') {
    return null;
  }
  const { state, application, found, left, failure, advice } = removal.data;
  const name = application ?? '';
  const done = () => {
    void queryClient.invalidateQueries({ queryKey: ['live'] });
    void queryClient.invalidateQueries({ queryKey: ['release'] });
    setTyped('');
    setCode(false);
    close.mutate();
  };

  return (
    <div className="removal-backdrop">
      <section className="removal" role="dialog" aria-modal="true" aria-label="Remove from AWS">
        <h2>Remove {name} from AWS</h2>

        {state === 'listing' && <Progress label={`Finding what is in AWS for ${name}…`} />}

        {state === 'listed' && (
          <form
            onSubmit={(event) => {
              event.preventDefault();
              confirm.mutate({ name: typed, code });
            }}
          >
            <Warning />
            <p>This is removed from AWS:</p>
            <ul className="removal-parts">
              {removalParts(found).map((part) => (
                <li key={`${part.kind} ${part.name} ${part.region ?? ''}`}>{removalPart(part)}</li>
              ))}
            </ul>
            {hasCodeInAws(found) && (
              <label className="removal-code">
                <input type="checkbox" checked={code} onChange={(event) => setCode(event.target.checked)} />
                <span>
                  Also delete your code kept in AWS. Only the copy on this computer is then left, and it is put in AWS
                  again on your next release. Left unticked, your code in AWS is kept.
                </span>
              </label>
            )}
            <label className="removal-name">
              <span>
                To remove it for good, type <strong>{name}</strong>
              </span>
              <input
                value={typed}
                onChange={(event) => setTyped(event.target.value)}
                autoComplete="off"
                spellCheck={false}
                aria-label="Name of the application to remove"
              />
            </label>
            {confirm.isError && <p className="problem">{refusedWords(confirm.error)}</p>}
            <div className="removal-actions">
              <button type="submit" className="danger" disabled={typed !== name || confirm.isPending}>
                Remove from AWS for good
              </button>
              <button type="button" className="secondary" onClick={done}>
                Keep it
              </button>
            </div>
          </form>
        )}

        {state === 'nothing' && (
          <>
            <p>Nothing in AWS is named after {name}, so there is nothing to remove.</p>
            <button type="button" onClick={done}>
              Close
            </button>
          </>
        )}

        {state === 'removing' && (
          <>
            <Progress label={`Removing ${name} from AWS…`} />
            <p className="detail">This can take half an hour, as AWS is slow to remove the web site's distribution.</p>
          </>
        )}

        {state === 'removed' && (
          <>
            <p>Removed {name} from AWS. Your next release sets it up again from the start.</p>
            <Warning />
            <button type="button" onClick={done}>
              Close
            </button>
          </>
        )}

        {(state === 'failed' || state === 'advising') && (
          <>
            <p className="problem">{removalFailure(failure)}</p>
            {left.length > 0 && (
              <>
                <p>Still in AWS:</p>
                <ul className="removal-parts">
                  {left.map((part) => (
                    <li key={`${part.kind} ${part.name} ${part.region ?? ''}`}>{removalPart(part)}</li>
                  ))}
                </ul>
              </>
            )}
            {state === 'advising' && <Progress label="Working out what to do…" />}
            {advice && <p className="removal-advice">{advice}</p>}
            {help.isError && <p className="problem">{refusedWords(help.error)}</p>}
            {state === 'failed' && (
              <div className="removal-actions">
                {failure !== 'not_connected' && (
                  <button type="button" disabled={help.isPending} onClick={() => help.mutate()}>
                    {advice ? 'Ask again' : 'Ask for help'}
                  </button>
                )}
                <button type="button" className="secondary" onClick={done}>
                  Close
                </button>
              </div>
            )}
          </>
        )}
      </section>
    </div>
  );
}
