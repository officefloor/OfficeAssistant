import { describe, expect, it } from 'vitest';
import { REGIONS, regionName, suggestRegion } from './regions';

describe('regions', () => {
  it('suggests the Region nearest the time zone', () => {
    expect(suggestRegion('Australia/Perth')).toBe('ap-southeast-2');
    expect(suggestRegion('Pacific/Auckland')).toBe('ap-southeast-2');
    expect(suggestRegion('Europe/London')).toBe('eu-west-2');
    expect(suggestRegion('Europe/Berlin')).toBe('eu-central-1');
    expect(suggestRegion('America/Toronto')).toBe('ca-central-1');
    expect(suggestRegion('America/Los_Angeles')).toBe('us-west-2');
    expect(suggestRegion('America/New_York')).toBe('us-east-1');
    expect(suggestRegion('America/Sao_Paulo')).toBe('sa-east-1');
    expect(suggestRegion('Asia/Kolkata')).toBe('ap-south-1');
    expect(suggestRegion('Asia/Singapore')).toBe('ap-southeast-1');
  });

  it('suggests one offered, or Virginia when not known', () => {
    expect(suggestRegion(undefined)).toBe('us-east-1');
    expect(suggestRegion('Etc/UTC')).toBe('us-east-1');
    for (const zone of ['Australia/Sydney', 'Europe/Paris', 'Asia/Tokyo', 'Africa/Lagos', 'America/Chicago']) {
      expect(REGIONS.map((region) => region.id)).toContain(suggestRegion(zone));
    }
  });

  it('names each Region as a person knows the place', () => {
    expect(regionName('ap-southeast-2')).toBe('Australia, Sydney');
    expect(regionName('xx-nowhere-1')).toBe('xx-nowhere-1');
  });
});
