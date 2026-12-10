import type { CourtInput } from './DocumentApi';

export const COURT_CLAIMS_STATEMENT: string = 'claims.statement';
export const COURT_FACTS_STATEMENT: string = 'facts.statement';
export const COURT_TOTAL_CURRENCY: string = 'claims.totalCurrency';
export const COURT_CNY: string = '人民币（CNY）';

export interface CourtNarratives {
  claims: string;
  facts: string;
}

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

function date(value: string): string {
  const iso = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value);
  return iso === null ? '' : iso[1] + '年' + Number(iso[2]).toString() + '月' + Number(iso[3]).toString() + '日';
}

function amount(value: string, currency: string): string {
  if (!/^\d+(?:\.\d{1,2})?$/.test(value)) return '';
  const parts = value.split('.');
  const formatted = parts[0].replace(/\B(?=(\d{3})+(?!\d))/g, ',') +
    (parts.length === 2 && !/^0+$/.test(parts[1]) ? '.' + parts[1] : '');
  if (['人民币', '人民币元', 'CNY', COURT_CNY].includes(currency)) return '人民币 ' + formatted + ' 元';
  return currency === '' ? '' : formatted + ' ' + currency;
}

export function buildCourtNarratives(inputs: CourtInput[]): CourtNarratives {
  const currency = value(inputs, COURT_TOTAL_CURRENCY);
  const principal = amount(value(inputs, 'claims.principal.amount'), currency);
  const claims: string[] = [];
  const facts: string[] = [];
  const lender = value(inputs, 'facts.contract.lender');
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

  const agreement = date(value(inputs, 'facts.contract.signDate'));
  const given = date(value(inputs, 'facts.provision.date'));
  const agreed = amount(value(inputs, 'facts.loan.agreedAmount'), currency);
  if (agreed !== '') {
    const subject = lender !== '' && borrower !== '' ? borrower + '向' + lender + '借款' : '约定借款金额为';
    facts.push((agreement === '' ? '' : agreement + '，') + subject + agreed + '。');
  }
  const actual = amount(value(inputs, 'facts.loan.actualAmount') || value(inputs, 'facts.provision.amount'), currency);
  const method = value(inputs, 'facts.loan.provisionMethod') || value(inputs, 'facts.provision.method');
  if (actual !== '') {
    facts.push((given === '' ? '' : given + '，') + lender + (method === '' || method === '其他' ? '' : '通过' + method) +
      '实际交付款项' + actual + '。');
  }
  const due = date(value(inputs, 'facts.term.endDate'));
  if (due !== '') facts.push('约定还款期限至' + due + '。');
  if (value(inputs, 'facts.interest.hasAgreedRate') === '无约定利率') facts.push('双方未约定利率。');

  const paid = amount(value(inputs, 'facts.repayment.principalPaid'), currency);
  const extra = value(inputs, 'facts.otherMatters').split(/[\r\n]+/).map((line: string): string => line.trim());
  const repayment = extra.find((line: string): boolean => /^.{0,32}(?:归还|偿还|已还)(?:借款)?本金[^。！？]{1,25}[。]?$/.test(line)
    && /\d{4}\s*年\s*\d{1,2}\s*月\s*\d{1,2}\s*日/.test(line));
  if (repayment !== undefined) {
    facts.push(repayment.endsWith('。') ? repayment : repayment + '。');
  } else if (paid !== '') {
    facts.push('已归还本金' + paid + '。');
  }
  const asOf = date(value(inputs, 'claims.principal.asOfDate'));
  if (principal !== '') facts.push((asOf === '' ? '' : '截至' + asOf + '，') + '尚欠本金' + principal + '。');
  const evidence = value(inputs, 'facts.evidenceList').replace(/[\r\n]+/g, '、');
  if (evidence !== '') facts.push('证据包括' + evidence.replace(/^证据(?:包括|有)[：:]?/, '').replace(/[。；]$/, '') + '。');
  for (const line of extra) {
    if (line !== '' && line !== repayment && !facts.join('').includes(line) &&
      !facts.some((sentence: string): boolean => line.includes(sentence))) facts.push(line);
  }
  return { claims: claims.join('\n'), facts: facts.join('\n') };
}
