import type { Allowance, AwsCosts, BudgetAnswer } from './api';

// Dollars as the person reads them. AWS bills in US dollars
export function dollars(amount: string): string {
  return `$${amount}`;
}

// How spending stands against the running budget: past it, expected to pass
// it, or within it. Null until AWS has worked it out
export function budgetStands(costs: AwsCosts): { words: string; isProblem: boolean } | null {
  if (costs.budget === undefined || costs.spent === undefined) {
    return null;
  }
  const budget = Number(costs.budget);
  if (Number(costs.spent) > budget) {
    return { words: `Past your ${dollars(costs.budget)} budget`, isProblem: true };
  } else if (costs.forecast !== undefined && Number(costs.forecast) > budget) {
    return { words: `Expected to pass your ${dollars(costs.budget)} budget this month`, isProblem: true };
  }
  return { words: `Within your ${dollars(costs.budget)} budget`, isProblem: false };
}

// The month as the person reads it, from its first day. In UTC, as AWS's is
export function monthName(day: string): string {
  return new Date(`${day}T00:00:00Z`).toLocaleDateString('en', { month: 'short', year: 'numeric', timeZone: 'UTC' });
}

export function dayName(day: string): string {
  return new Date(`${day}T00:00:00Z`).toLocaleDateString('en-GB', { day: 'numeric', month: 'long', timeZone: 'UTC' });
}

// How much of a free allowance AWS expects to be used this month
export function allowanceWords(allowance: Allowance): string {
  const most = Math.max(allowance.used, allowance.forecast ?? 0);
  const part = (most * 100) / allowance.limit;
  const percent = part > 0 && part < 1 ? 'under 1%' : `${Math.round(part)}%`;
  return `${allowance.service}: ${percent} of what is free expected to be used this month`;
}

// Whether something is growing, so the AI is offered
export function isGrowing(costs: AwsCosts): boolean {
  return budgetStands(costs)?.isProblem === true || (costs.allowances ?? []).some((allowance) => allowance.near);
}

const BUDGET_REFUSED: Record<Exclude<BudgetAnswer, 'set'>, string> = {
  not_an_amount: 'Give an amount in dollars, such as 10 or 25.50.',
  not_an_email: 'Give the email address AWS should write to, such as you@example.com.',
  not_connected: 'You are no longer connected to AWS. Connect from Settings, then try again.',
  billing_page: "Your costs are on AWS's Billing page, where you can set a spend limit instead.",
  failed: 'AWS did not set the budget. Try again in a moment. Your release can go on without it.'
};

export function budgetRefused(answer: BudgetAnswer | null): string | null {
  return answer === 'set' ? null : answer === null ? BUDGET_REFUSED.failed : BUDGET_REFUSED[answer];
}
