import type { CourtField, CourtInput } from './DocumentApi';

class JsonTree {
  private children: Map<string, JsonTree> = new Map<string, JsonTree>();
  private leaf: string = '';

  set(parts: string[], encoded: string): void {
    if (parts.length === 0) {
      this.leaf = encoded;
      return;
    }
    let child = this.children.get(parts[0]);
    if (child === undefined) {
      child = new JsonTree();
      this.children.set(parts[0], child);
    }
    child.set(parts.slice(1), encoded);
  }

  encode(): string {
    if (this.leaf !== '') return this.leaf;
    const keys = Array.from(this.children.keys());
    if (keys.length > 0 && /^[0-9]+$/.test(keys[0])) {
      return '[' + keys.sort((left: string, right: string) => Number(left) - Number(right))
        .map((key: string) => this.children.get(key)?.encode() ?? 'null').join(',') + ']';
    }
    return '{' + keys.map((key: string) => JSON.stringify(key) + ':' +
      (this.children.get(key)?.encode() ?? 'null')).join(',') + '}';
  }

  childKeys(): string[] {
    return Array.from(this.children.keys());
  }

  childJson(key: string): string {
    return this.children.get(key)?.encode() ?? 'null';
  }
}

export function courtFieldPath(path: string, row: number): string {
  return path.replace('.*.', '.' + row.toString() + '.');
}

export function courtRows(path: string, inputs: CourtInput[]): number[] {
  const prefix = path + '.';
  const rows = new Set<number>();
  for (const input of inputs) {
    if (input.path.startsWith(prefix)) {
      const index = input.path.slice(prefix.length).split('.')[0];
      if (/^[0-9]+$/.test(index)) rows.add(Number(index));
    }
  }
  return Array.from(rows).sort((left: number, right: number) => left - right);
}

interface CourtFieldReuse {
  label: string;
  value: string;
}

function inputValue(path: string, inputs: CourtInput[]): string {
  return inputs.find((input: CourtInput) => input.path === path)?.value ?? '';
}

function copyValue(source: string, label: string, inputs: CourtInput[]): CourtFieldReuse | undefined {
  const value = inputValue(source, inputs);
  return value.trim() === '' ? undefined : { label, value };
}

function copyPartyName(party: string, label: string, inputs: CourtInput[]): CourtFieldReuse | undefined {
  const rows = courtRows(party, inputs);
  return rows.length === 1 ? copyValue(party + '.' + rows[0].toString() + '.name', label, inputs) : undefined;
}

export function courtFieldReuse(path: string, inputs: CourtInput[]): CourtFieldReuse | undefined {
  if (inputValue(path, inputs).trim() !== '') return undefined;
  switch (path) {
    case 'facts.contract.lender':
    case 'signatures.0.signatory':
      return copyPartyName('parties.plaintiff', '带入原告姓名或名称', inputs);
    case 'facts.contract.borrower':
      return copyPartyName('parties.defendant', '带入被告姓名或名称', inputs);
    case 'facts.loan.actualAmount':
      return copyValue('facts.loan.agreedAmount', '同约定借款金额', inputs);
    case 'facts.provision.amount':
      return copyValue('facts.loan.actualAmount', '同实际提供金额', inputs);
    case 'claims.interest.asOfDate':
      return copyValue('claims.principal.asOfDate', '同本金计算截止日期', inputs);
    default:
      return undefined;
  }
}

export function appliesToCourtField(field: CourtField, row: number, inputs: CourtInput[],
  fields: CourtField[] = []): boolean {
  if (field.when === undefined || field.when === null) return true;
  const condition = courtFieldPath(field.when, row);
  if (inputs.find((input: CourtInput) => input.path === condition)?.value !== field.equalsValue) return false;
  const parent = fields.find((candidate: CourtField) => candidate.path === field.when);
  return parent === undefined || appliesToCourtField(parent, row, inputs, fields);
}

export function showsCourtField(field: CourtField, row: number, inputs: CourtInput[], fields: CourtField[],
  showOptional: boolean): boolean {
  return appliesToCourtField(field, row, inputs, fields) &&
    (showOptional || field.required || inputValue(courtFieldPath(field.path, row), inputs).trim() !== '');
}

export class CourtDateInputError extends Error {
  path: string;

  constructor(path: string, field: CourtField) {
    const examples = field.type === 'PARTIAL_DATE' ? '2026-12 或 2026-12-01' : '2026-12-01';
    super(field.label + '：请输入有效日期，例如 ' + examples + '。');
    this.path = path;
  }
}

function encodeCourtDate(field: CourtField, input: CourtInput): string {
  const pattern = field.type === 'PARTIAL_DATE' ? /^(\d{4})-(\d{1,2})(?:-(\d{1,2}))?$/ :
    /^(\d{4})-(\d{1,2})-(\d{1,2})$/;
  const parts = pattern.exec(input.value.trim());
  if (parts === null) throw new CourtDateInputError(input.path, field);

  const month = Number(parts[2]);
  const dayText = parts[3] ?? '';
  const day = dayText === '' ? 1 : Number(dayText);
  const calendar = new Date(0);
  calendar.setUTCFullYear(Number(parts[1]), month - 1, day);
  if (calendar.getUTCMonth() !== month - 1 || calendar.getUTCDate() !== day) {
    throw new CourtDateInputError(input.path, field);
  }
  const yearMonth = parts[1] + '-' + parts[2].padStart(2, '0');
  return JSON.stringify(dayText === '' ? yearMonth : yearMonth + '-' + dayText.padStart(2, '0'));
}

export function encodeCourtFields(fields: CourtField[], inputs: CourtInput[]): string {
  const tree = new JsonTree();
  for (const input of inputs) {
    const parts = input.path.split('.');
    const definition = fields.find((field: CourtField) => field.path === input.path.replace(/\.[0-9]+\./, '.*.'));
    const repeatIndex = parts.find((part: string) => /^[0-9]+$/.test(part));
    if (input.path.startsWith('parties.agents.') &&
      inputs.find((entry: CourtInput) => entry.path === 'parties.agentPresence')?.value !== '有') continue;
    if (definition === undefined || input.value.trim() === '') continue;
    const unresolvedInterest = definition.when === 'claims.interest.requested' &&
      inputValue('claims.interest.requested', inputs) === '';
    if (!unresolvedInterest &&
      !appliesToCourtField(definition, repeatIndex === undefined ? 0 : Number(repeatIndex), inputs, fields)) continue;
    let encoded = JSON.stringify(input.value);
    if (definition.type === 'AMOUNT' || definition.type === 'RATE') {
      // Write the exact decimal lexeme to the transport without passing through a JS number.
      const digits = definition.type === 'RATE' ? 4 : 2;
      const pattern = new RegExp('^(0|[1-9][0-9]{0,15})(\\.[0-9]{1,' + digits.toString() + '})?$');
      if (!pattern.test(input.value)) throw new Error('请核对' + definition.label + '的数字格式');
      encoded = input.value;
    } else if (definition.type === 'DATE' || definition.type === 'PARTIAL_DATE') {
      encoded = encodeCourtDate(definition, input);
    } else if (definition.type === 'MULTIPLE' || definition.type === 'REFERENCES') {
      encoded = JSON.stringify(input.value.split('\n'));
    }
    tree.set(parts, encoded);
  }
  return '[' + tree.childKeys().map((key: string) => '{"code":' + JSON.stringify(key) +
    ',"value":' + tree.childJson(key) + ',"source":{"kind":"MANUAL"}}').join(',') + ']';
}
