import type { CourtInput } from './DocumentApi';
import { courtRows } from './CourtFormDraft';

export const INTEREST_REQUESTED: string = 'claims.interest.requested';
export const LOAN_AMOUNTS: string[] = ['facts.loan.agreedAmount', 'facts.loan.actualAmount', 'facts.provision.amount'];

export function compactFieldValue(inputs: CourtInput[], path: string): string {
  return inputs.find((input: CourtInput) => input.path === path)?.value ?? '';
}

export function compactSection(path: string): string {
  const root = path.split('.')[0];
  if (root === 'facts' || root === 'parties' || root === 'signatures') return root;
  return 'claims';
}

export function compactDetail(path: string): string {
  if (path === 'claims.statement' || path === 'facts.statement') return '';
  if (path.startsWith('claims.') && !path.startsWith('claims.principal.') && !path.startsWith('claims.interest.') &&
    !path.startsWith('claims.total')) return 'otherClaims';
  if (!path.startsWith('facts.')) return '';
  const section = path.split('.')[1];
  switch (section) {
    case 'contract':
      return path.endsWith('.lender') || path.endsWith('.borrower') ? '' : 'agreement';
    case 'term': return 'agreement';
    case 'repayment':
    case 'overdue': return 'repayment';
    case 'interest': return 'agreement';
    case 'security':
    case 'securityContract':
    case 'maximumSecurity':
    case 'registration':
    case 'guarantee':
    case 'otherSecurity': return 'security';
    case 'otherMatters':
    case 'basis':
    case 'evidenceList': return 'evidence';
    default: return '';
  }
}

export function samePartyRoles(inputs: CourtInput[]): CourtInput[] {
  const plaintiffs = courtRows('parties.plaintiff', inputs);
  const defendants = courtRows('parties.defendant', inputs);
  if (plaintiffs.length !== 1 || defendants.length !== 1) return [];
  const lender = compactFieldValue(inputs, 'parties.plaintiff.' + plaintiffs[0].toString() + '.name');
  const borrower = compactFieldValue(inputs, 'parties.defendant.' + defendants[0].toString() + '.name');
  const roles: CourtInput[] = [
    { path: 'facts.contract.lender', value: lender },
    { path: 'facts.contract.borrower', value: borrower }
  ];
  if (roles.some((role: CourtInput) => {
    const existing = compactFieldValue(inputs, role.path);
    return role.value.trim() === '' || (existing.trim() !== '' && existing !== role.value);
  })) return [];
  return roles.filter((role: CourtInput) => compactFieldValue(inputs, role.path).trim() === '');
}

function cents(value: string): string {
  if (!/^(0|[1-9][0-9]{0,15})(\.[0-9]{1,2})?$/.test(value)) return '';
  const parts = value.split('.');
  return (parts[0] + (parts[1] ?? '').padEnd(2, '0')).replace(/^0+(?=\d)/, '');
}

export function canShareLoanAmount(inputs: CourtInput[]): boolean {
  const filled = LOAN_AMOUNTS.map((path: string) => compactFieldValue(inputs, path)).filter((value: string) => value !== '');
  if (filled.length < 2) return true;
  const first = cents(filled[0]);
  return filled.every((value: string) => value === filled[0] || (first !== '' && cents(value) === first));
}

function addDigits(left: string, right: string): string {
  const size = Math.max(left.length, right.length);
  const a = left.padStart(size, '0');
  const b = right.padStart(size, '0');
  let carry = 0;
  let result = '';
  for (let i = size - 1; i >= 0; i--) {
    const digit = Number(a[i]) + Number(b[i]) + carry;
    result = (digit % 10).toString() + result;
    carry = Math.floor(digit / 10);
  }
  return (carry === 0 ? result : carry.toString() + result).padStart(3, '0');
}

export function compactTotalSuggestion(inputs: CourtInput[]): string {
  const currency = compactFieldValue(inputs, 'claims.totalCurrency').trim();
  const note = compactFieldValue(inputs, 'claims.principal.currencyNote').trim();
  const currencyLabels = ['', '人民币', '人民币元', 'CNY', '人民币（CNY）'];
  if (!currencyLabels.includes(currency) || !currencyLabels.includes(note)) return '';
  if (compactFieldValue(inputs, 'claims.totalCalculation').trim() !== '' ||
    inputs.some((input: CourtInput) => compactDetail(input.path) === 'otherClaims' && input.value.trim() !== '' &&
      (input.path === 'claims.otherRequests' || input.value !== '否'))) return '';
  const principal = compactFieldValue(inputs, 'claims.principal.amount');
  const principalCents = cents(principal);
  if (principalCents === '') return '';
  const mode = compactFieldValue(inputs, INTEREST_REQUESTED);
  if (mode === '否') return principal;
  if (mode !== '是' || compactFieldValue(inputs, 'claims.interest.toActualPayment') !== '否' ||
    compactFieldValue(inputs, 'claims.interest.asOfDate') === '' ||
    compactFieldValue(inputs, 'claims.interest.calculation').trim() === '') return '';
  const interestCents = cents(compactFieldValue(inputs, 'claims.interest.amount'));
  if (interestCents === '') return '';
  const total = addDigits(principalCents, interestCents);
  if (total.length > 18) return '';
  return total.slice(0, -2) + '.' + total.slice(-2);
}
