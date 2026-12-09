// The AWS Regions an application may run in: those every account has turned
// on, so none needs the person to turn one on first. Named as a person knows
// the place.
export const REGIONS: { id: string; name: string }[] = [
  { id: 'us-east-1', name: 'United States, Virginia' },
  { id: 'us-east-2', name: 'United States, Ohio' },
  { id: 'us-west-1', name: 'United States, California' },
  { id: 'us-west-2', name: 'United States, Oregon' },
  { id: 'ca-central-1', name: 'Canada' },
  { id: 'sa-east-1', name: 'Brazil, São Paulo' },
  { id: 'eu-west-1', name: 'Ireland' },
  { id: 'eu-west-2', name: 'United Kingdom, London' },
  { id: 'eu-west-3', name: 'France, Paris' },
  { id: 'eu-central-1', name: 'Germany, Frankfurt' },
  { id: 'eu-north-1', name: 'Sweden, Stockholm' },
  { id: 'ap-south-1', name: 'India, Mumbai' },
  { id: 'ap-southeast-1', name: 'Singapore' },
  { id: 'ap-southeast-2', name: 'Australia, Sydney' },
  { id: 'ap-northeast-1', name: 'Japan, Tokyo' },
  { id: 'ap-northeast-2', name: 'South Korea, Seoul' },
  { id: 'ap-northeast-3', name: 'Japan, Osaka' }
];

// Time zones nearest a Region, checked in order, first match wins
const NEAREST: [RegExp, string][] = [
  [/^(Australia|Pacific\/(Auckland|Chatham|Fiji|Port_Moresby|Noumea))/, 'ap-southeast-2'],
  [/^Asia\/(Tokyo)/, 'ap-northeast-1'],
  [/^Asia\/(Seoul)/, 'ap-northeast-2'],
  [/^Asia\/(Kolkata|Calcutta|Colombo|Kathmandu|Dhaka|Karachi)/, 'ap-south-1'],
  [/^(Asia|Indian)\//, 'ap-southeast-1'],
  [/^Europe\/(London|Belfast|Guernsey|Isle_of_Man|Jersey)/, 'eu-west-2'],
  [/^(Europe\/(Dublin|Lisbon)|Atlantic\/(Reykjavik|Canary|Madeira|Faroe))/, 'eu-west-1'],
  [/^Europe\/(Paris|Brussels|Monaco|Luxembourg|Madrid)/, 'eu-west-3'],
  [/^Europe\/(Stockholm|Oslo|Helsinki|Copenhagen|Tallinn|Riga|Vilnius)/, 'eu-north-1'],
  [/^Europe\//, 'eu-central-1'],
  [/^Africa\//, 'eu-west-1'],
  [/^America\/(Toronto|Montreal|Vancouver|Halifax|Winnipeg|Edmonton|Regina|St_Johns|Moncton|Whitehorse)/, 'ca-central-1'],
  [/^America\/(Los_Angeles|Denver|Phoenix|Boise|Anchorage|Juneau)|^Pacific\/Honolulu/, 'us-west-2'],
  [/^America\/(Chicago|Indiana|Detroit|Kentucky|Menominee|North_Dakota)/, 'us-east-2'],
  [/^America\/(Sao_Paulo|Argentina|Buenos_Aires|Santiago|Montevideo|Asuncion|Bogota|Lima|Caracas|La_Paz|Guayaquil|Recife|Fortaleza|Belem|Manaus|Bahia)/, 'sa-east-1']
];

// The Region suggested from the computer's time zone, as a business's
// customers are usually near it
export function suggestRegion(timeZone: string | undefined): string {
  for (const [zones, region] of NEAREST) {
    if (timeZone && zones.test(timeZone)) {
      return region;
    }
  }
  return 'us-east-1';
}

// The name of a Region, as a person knows the place
export function regionName(id: string): string {
  return REGIONS.find((region) => region.id === id)?.name ?? id;
}
