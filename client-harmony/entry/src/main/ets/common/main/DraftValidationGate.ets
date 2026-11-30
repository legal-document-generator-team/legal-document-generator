// D01 validation gate: a saved draft may only be confirmed after a passing check
// that belongs to the current revision (SPEC-04 / AC04).

export type ValidationIssueKind = 'MISSING' | 'CONFLICT';

export interface ValidationIssue {
  code: string;
  kind: ValidationIssueKind;
  message: string;
}

export interface ValidationResponse {
  valid: boolean;
  issues: ValidationIssue[];
  revision: number;
}

export interface ValidationGateway {
  validate(documentId: string, versionId: string, expectedRevision: number): Promise<ValidationResponse>;
}

export type ValidationState = 'unchecked' | 'checking' | 'valid' | 'invalid' | 'error';

export class DraftValidationGate {
  private gateway: ValidationGateway;
  private documentId: string;
  private versionId: string;
  private getRevision: () => number;
  private isDraftConfirmable: () => boolean;
  private stateValue: ValidationState = 'unchecked';
  private issuesValue: ValidationIssue[] = [];
  private validatedRevision: number = -1;
  private lastErrorValue: string = '';

  constructor(gateway: ValidationGateway, documentId: string, versionId: string,
    getRevision: () => number, isDraftConfirmable: () => boolean) {
    this.gateway = gateway;
    this.documentId = documentId;
    this.versionId = versionId;
    this.getRevision = getRevision;
    this.isDraftConfirmable = isDraftConfirmable;
  }

  get state(): ValidationState {
    return this.stateValue;
  }

  get issues(): ValidationIssue[] {
    return this.issuesValue;
  }

  get lastError(): string {
    return this.lastErrorValue;
  }

  get checkedRevision(): number {
    return this.validatedRevision;
  }

  async validate(): Promise<void> {
    const revision: number = this.getRevision();
    this.stateValue = 'checking';
    try {
      const response: ValidationResponse = await this.gateway.validate(this.documentId, this.versionId, revision);
      this.issuesValue = response.issues;
      this.validatedRevision = revision;
      this.lastErrorValue = '';
      this.stateValue = response.valid && response.issues.length === 0 ? 'valid' : 'invalid';
    } catch (error) {
      this.issuesValue = [];
      this.validatedRevision = -1;
      this.lastErrorValue = error instanceof Error ? error.message : 'validation failed';
      this.stateValue = 'error';
    }
  }

  // A saved revision validated without issues is required before confirmation or generation.
  canConfirm(): boolean {
    return this.stateValue === 'valid' &&
      this.validatedRevision === this.getRevision() &&
      this.isDraftConfirmable();
  }
}
