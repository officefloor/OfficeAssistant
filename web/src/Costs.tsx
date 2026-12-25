import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { askAboutCosts, fetchAwsCosts, openAwsCosts, setAwsBudget, type AwsCosts, type BudgetAnswer } from './api';
import { allowanceWords, budgetRefused, budgetStands, dayName, dollars, isGrowing, monthName } from './costs';

const COSTS = ['awsCosts'];

// The running budget: its amount, and where AWS emails, asked when it is made
function BudgetForm({ amount, withEmail, onSet }: { amount: string; withEmail: boolean; onSet?: () => void }) {
  const queryClient = useQueryClient();
  const [dollarsGiven, setDollars] = useState(amount);
  const [email, setEmail] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const set = useMutation({
    mutationFn: () => setAwsBudget(dollarsGiven.trim(), withEmail ? email.trim() : null),
    onSuccess: (answer: BudgetAnswer) => {
      setProblem(budgetRefused(answer));
      if (answer === 'set') {
        onSet?.();
      }
    },
    onError: () => setProblem(budgetRefused(null)),
    onSettled: () => queryClient.invalidateQueries({ queryKey: COSTS })
  });
  return (
    <form
      className="budget-form"
      onSubmit={(event) => {
        event.preventDefault();
        set.mutate();
      }}
    >
      <label>
        US dollars a month{' '}
        <input type="text" inputMode="decimal" value={dollarsGiven} onChange={(event) => setDollars(event.target.value)} autoComplete="off" />
      </label>
      {withEmail && (
        <label>
          Your email address{' '}
          <input type="email" value={email} onChange={(event) => setEmail(event.target.value)} autoComplete="email" />
        </label>
      )}
      <button type="submit" disabled={set.isPending || dollarsGiven.trim() === '' || (withEmail && email.trim() === '')}>
        Set budget
      </button>
      {set.isPending && (
        <div className="progress-track" role="progressbar" aria-label="Setting your budget in AWS">
          <div className="progress-fill" />
        </div>
      )}
      {problem && <p className="detail problem">{problem}</p>}
    </form>
  );
}

// Going live paused once, for the person to set their running budget, or go on
// without one
export function BudgetChoice() {
  const costs = useQuery({ queryKey: COSTS, queryFn: fetchAwsCosts, refetchInterval: 10000 }).data;
  if (costs?.status === 'read' && costs.budget !== undefined) {
    return <p className="detail budget-set">Your budget is {dollars(costs.budget)} a month. Press Continue release.</p>;
  }
  return (
    <div className="budget-choice">
      <BudgetForm amount="10" withEmail />
      <p className="detail">
        AWS emails you at 80% of it, and if it expects the month to pass it. With 0, it emails at the first cent. It only
        tells you: it never stops your website. The budget costs nothing.
      </p>
    </div>
  );
}

// The account's costs, as AWS gives them
export function AwsCostsCard() {
  const queryClient = useQueryClient();
  const costs = useQuery({
    queryKey: COSTS,
    queryFn: fetchAwsCosts,
    // Sooner while waiting on AWS, or the AI
    refetchInterval: (query) => (query.state.data?.reading || query.state.data?.advising ? 2000 : 10000)
  }).data;
  const open = useMutation({ mutationFn: openAwsCosts });
  if (!costs) {
    return null;
  }
  const refused = open.isError && <p className="problem">AWS's Billing page could not be opened. Try again.</p>;
  if (costs.status === 'billing_page') {
    return (
      <div className="aws-costs">
        <p className="detail">Your running costs are on AWS's Billing page, where you can also set a spend limit.</p>
        <button type="button" className="secondary" disabled={open.isPending} onClick={() => open.mutate()}>
          See your costs
        </button>
        {refused}
      </div>
    );
  }
  if (costs.status === 'not_read') {
    return costs.reading ? (
      <div className="aws-costs">
        <p className="detail">Reading your costs from AWS…</p>
        <div className="progress-track" role="progressbar" aria-label="Reading your costs from AWS">
          <div className="progress-fill" />
        </div>
      </div>
    ) : null;
  }
  return (
    <details className="aws-costs">
      <summary>See your costs</summary>
      {costs.status === 'read' ? <BudgetFigures costs={costs} /> : (
        <>
          <p className="detail">Set a budget, so AWS works out what you spend and emails you as you near it.</p>
          <BudgetForm amount="10" withEmail />
        </>
      )}
      {costs.credits !== undefined && <p className="detail">{dollars(costs.credits)} of credits left.</p>}
      {(costs.allowances ?? []).length > 0 && (
        <ul className="cost-allowances">
          {costs.allowances?.map((allowance, at) => (
            <li key={at} title={allowance.what}>
              {allowanceWords(allowance)}
              {allowance.near && <strong className="problem"> Getting close to the free limit</strong>}
            </li>
          ))}
        </ul>
      )}
      {isGrowing(costs) && !costs.advising && (
        <button
          type="button"
          onClick={() => void askAboutCosts().finally(() => queryClient.invalidateQueries({ queryKey: COSTS }))}
        >
          Ask the AI about this
        </button>
      )}
      {costs.advising && (
        <>
          <p className="detail">Your AI is looking at your costs…</p>
          <div className="progress-track" role="progressbar" aria-label="Your AI is looking at your costs">
            <div className="progress-fill" />
          </div>
        </>
      )}
      {costs.advice && <p className="cost-advice">{costs.advice}</p>}
      <button type="button" className="secondary" disabled={open.isPending} onClick={() => open.mutate()}>
        Open AWS's Billing pages
      </button>
      {refused}
    </details>
  );
}

function BudgetFigures({ costs }: { costs: AwsCosts }) {
  const [changing, setChanging] = useState(false);
  const stands = budgetStands(costs);
  const months = costs.months ?? [];
  const most = Math.max(...months.map((each) => Number(each.spent)), 0);
  return (
    <>
      {costs.spent === undefined ? (
        <p className="detail">AWS is working out your costs. It can take a day after the budget is set.</p>
      ) : (
        <p className="cost-spent">
          <strong>{dollars(costs.spent)}</strong> billed since {dayName(costs.month ?? '')}
        </p>
      )}
      {stands && <p className={stands.isProblem ? 'problem' : 'detail'}>{stands.words}</p>}
      {costs.forecast !== undefined && <p className="detail">AWS expects {dollars(costs.forecast)} for the whole month.</p>}
      {most > 0 && (
        <table className="cost-months">
          <caption>Billed each month, in US dollars</caption>
          <tbody>
            {months.map((each) => (
              <tr key={each.month}>
                <th scope="row">{monthName(each.month)}</th>
                <td className="cost-bar">
                  <div style={{ width: `${(Number(each.spent) * 100) / most}%` }} />
                </td>
                <td>{dollars(each.spent)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {changing ? (
        <BudgetForm amount={costs.budget ?? '10'} withEmail={false} onSet={() => setChanging(false)} />
      ) : (
        <button type="button" className="secondary" onClick={() => setChanging(true)}>
          Change your {dollars(costs.budget ?? '')} budget
        </button>
      )}
    </>
  );
}
