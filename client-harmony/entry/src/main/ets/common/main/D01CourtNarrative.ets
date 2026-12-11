import type { CourtInput } from './DocumentApi';

export const COURT_CLAIMS_STATEMENT: string = 'claims.statement';
export const COURT_FACTS_STATEMENT: string = 'facts.statement';
export const COURT_TOTAL_CURRENCY: string = 'claims.totalCurrency';
export const COURT_CNY: string = '人民币（CNY）';

export function mentionsNonCny(source: string): boolean {
  return /外币|美元|美金|欧元|英镑|日元|港元|港币|澳元|新加坡元|加元|韩元|瑞士法郎|(?:^|[^A-Za-z])(?:USD|EUR|JPY|GBP|HKD|AUD|CAD|KRW|CHF|SGD)(?![A-Za-z])/i.test(source);
}

export function courtCurrencyDefault(inputs: CourtInput[], source: string): string {
  const currency = inputs.find((input: CourtInput): boolean => input.path === COURT_TOTAL_CURRENCY)?.value ?? '';
  return currency.trim() === '' && !mentionsNonCny(source) ? COURT_CNY : '';
}

function value(inputs: CourtInput[], path: string): string {
  return inputs.find((input: CourtInput): boolean => input.path === path)?.value.trim() ?? '';
}

function amount(value: string, currency: string): string {
  if (!/^\d+(?:\.\d{1,2})?$/.test(value)) return '';
  const parts = value.split('.');
  const formatted = parts[0].replace(/\B(?=(\d{3})+(?!\d))/g, ',') +
    (parts.length === 2 && !/^0+$/.test(parts[1]) ? '.' + parts[1] : '');
  if (['人民币', '人民币元', 'CNY', COURT_CNY].includes(currency)) return '人民币 ' + formatted + ' 元';
  return currency === '' ? '' : formatted + ' ' + currency;
}

export function buildCourtClaims(inputs: CourtInput[]): string {
  const currency = value(inputs, COURT_TOTAL_CURRENCY);
  const principal = amount(value(inputs, 'claims.principal.amount'), currency);
  const claims: string[] = [];
  const borrower = value(inputs, 'facts.contract.borrower');
  const isDefendant = borrower !== '' && inputs.some((input: CourtInput): boolean =>
    /^parties\.defendant\.\d+\.name$/.test(input.path) && input.value.trim() === borrower);
  if (principal !== '') {
    claims.push('请求判令' + (isDefendant ? '被告' + borrower : '') + '偿还借款本金' + principal + '。');
  }
  const asksInterest = value(inputs, 'claims.interest.requested');
  const interest = amount(value(inputs, 'claims.interest.amount'), currency);
  if (asksInterest === '否') claims.push('不主张利息。');
  if (asksInterest === '是' && interest !== '') claims.push('请求支付利息' + interest + '。');
  if (value(inputs, 'claims.litigationCosts') === '是') claims.push('请求由被告承担诉讼费用。');
  const otherClaims = value(inputs, 'claims.otherRequests');
  if (otherClaims !== '' && !claims.join('').includes(otherClaims)) claims.push(otherClaims);

  return claims.join('\n');
}
