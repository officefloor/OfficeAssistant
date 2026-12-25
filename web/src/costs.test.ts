import { describe, expect, it } from 'vitest';
import type { AwsCosts } from './api';
import { allowanceWords, budgetRefused, budgetStands, dayName, isGrowing, monthName } from './costs';

const read = (given: Partial<AwsCosts>): AwsCosts => ({ status: 'read', budget: '10', ...given });

describe('the costs card', () => {
  it('says how spending stands against the budget', () => {
    expect(budgetStands(read({ spent: '3.22', forecast: '7' }))).toEqual({ words: 'Within your $10 budget', isProblem: false });
    expect(budgetStands(read({ spent: '10' }))).toEqual({ words: 'Within your $10 budget', isProblem: false });
    expect(budgetStands(read({ spent: '3.22', forecast: '12' }))?.words).toBe('Expected to pass your $10 budget this month');
    expect(budgetStands(read({ spent: '10.01', forecast: '12' }))?.words).toBe('Past your $10 budget');
    expect(budgetStands(read({ budget: '0', spent: '0.01' }))?.words).toBe('Past your $0 budget');
  });

  it('claims nothing AWS has not worked out', () => {
    expect(budgetStands(read({}))).toBeNull();
    expect(budgetStands({ status: 'no_budget', spent: '1' })).toBeNull();
    expect(isGrowing(read({}))).toBe(false);
  });

  it('offers the AI once something is growing', () => {
    const allowance = { service: 'AWS Lambda', used: 500, forecast: 860, limit: 1000, near: true };
    expect(isGrowing(read({ spent: '1', allowances: [allowance] }))).toBe(true);
    expect(isGrowing(read({ spent: '1', allowances: [{ ...allowance, near: false }] }))).toBe(false);
    expect(isGrowing(read({ spent: '11' }))).toBe(true);
    expect(allowanceWords(allowance)).toBe('AWS Lambda: 86% of what is free expected to be used this month');
    expect(allowanceWords({ ...allowance, used: 1, forecast: undefined })).toContain('under 1% of what is free');
  });

  it('names months as AWS counts them, whatever the time zone', () => {
    expect(monthName('2026-11-01')).toBe('Nov 2026');
    expect(dayName('2026-12-01')).toBe('1 December');
  });

  it('says why a budget was not set', () => {
    expect(budgetRefused('set')).toBeNull();
    expect(budgetRefused('not_an_email')).toContain('email address');
    expect(budgetRefused(null)).toContain('Your release can go on without it');
  });
});
