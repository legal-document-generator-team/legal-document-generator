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

export function appliesToCourtField(field: CourtField, row: number, inputs: CourtInput[],
  fields: CourtField[] = []): boolean {
  if (field.when === undefined || field.when === null) return true;
  const condition = courtFieldPath(field.when, row);
  if (inputs.find((input: CourtInput) => input.path === condition)?.value !== field.equalsValue) return false;
  const parent = fields.find((candidate: CourtField) => candidate.path === field.when);
  return parent === undefined || appliesToCourtField(parent, row, inputs);
}

export function encodeCourtFields(fields: CourtField[], inputs: CourtInput[]): string {
  const tree = new JsonTree();
  for (const input of inputs) {
    const parts = input.path.split('.');
    const definition = fields.find((field: CourtField) => field.path === input.path.replace(/\.[0-9]+\./, '.*.'));
    const repeatIndex = parts.find((part: string) => /^[0-9]+$/.test(part));
    if (input.path.startsWith('parties.agents.') &&
      inputs.find((entry: CourtInput) => entry.path === 'parties.agentPresence')?.value !== '有') continue;
    if (definition === undefined || input.value.trim() === '' ||
      !appliesToCourtField(definition, repeatIndex === undefined ? 0 : Number(repeatIndex), inputs, fields)) continue;
    let encoded = JSON.stringify(input.value);
    if (definition.type === 'AMOUNT' || definition.type === 'RATE') {
      // Write the exact decimal lexeme to the transport without passing through a JS number.
      const digits = definition.type === 'RATE' ? 4 : 2;
      const pattern = new RegExp('^(0|[1-9][0-9]{0,15})(\\.[0-9]{1,' + digits.toString() + '})?$');
      if (!pattern.test(input.value)) throw new Error('请核对' + definition.label + '的数字格式');
      encoded = input.value;
    } else if (definition.type === 'MULTIPLE' || definition.type === 'REFERENCES') {
      encoded = JSON.stringify(input.value.split('\n'));
    }
    tree.set(parts, encoded);
  }
  return '[' + tree.childKeys().map((key: string) => '{"code":' + JSON.stringify(key) +
    ',"value":' + tree.childJson(key) + ',"source":{"kind":"MANUAL"}}').join(',') + ']';
}
