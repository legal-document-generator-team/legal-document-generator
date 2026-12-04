// D01 confirmation coordinator: a snapshot may only be created for a saved draft whose
// validation passed for the current revision (SPEC-03/04). Repeated confirmation of the
// same revision reuses the existing snapshot instead of creating a second one.

export interface ConfirmationResult {
  snapshotId: string;
  revision: number;
  status: string;
}

export interface ConfirmationGateway {
  confirm(documentId: string, versionId: string, expectedRevision: number): Promise<ConfirmationResult>;
}

export class ConfirmationFailure extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string) {
    super(code);
    this.name = 'ConfirmationFailure';
    this.status = status;
    this.code = code;
  }
}

export class ConfirmationCoordinator {
  private gateway: ConfirmationGateway;
  private documentId: string;
  private versionId: string;
  private getRevision: () => number;
  private isDraftSaved: () => boolean;
  private isValidationPassing: () => boolean;
  private snapshotIdValue: string = '';
  private sourceRevision: number = -1;
  private confirmedRevision: number = -1;

  constructor(gateway: ConfirmationGateway, documentId: string, versionId: string,
    getRevision: () => number, isDraftSaved: () => boolean, isValidationPassing: () => boolean) {
    this.gateway = gateway;
    this.documentId = documentId;
    this.versionId = versionId;
    this.getRevision = getRevision;
    this.isDraftSaved = isDraftSaved;
    this.isValidationPassing = isValidationPassing;
  }

  get snapshotId(): string {
    return this.snapshotIdValue;
  }

  canReuseSnapshot(): boolean {
    const revision = this.getRevision();
    return this.snapshotIdValue !== '' && this.isDraftSaved() &&
      (revision === this.sourceRevision || revision === this.confirmedRevision);
  }

  async confirm(): Promise<ConfirmationResult> {
    if (this.canReuseSnapshot()) {
      return { snapshotId: this.snapshotIdValue, revision: this.confirmedRevision, status: 'CONFIRMED' };
    }
    if (!this.isDraftSaved()) {
      throw new Error('a saved draft is required before confirmation');
    }
    if (!this.isValidationPassing()) {
      throw new Error('validation must pass before confirmation');
    }
    const revision: number = this.getRevision();
    const result: ConfirmationResult = await this.gateway.confirm(this.documentId, this.versionId, revision);
    this.snapshotIdValue = result.snapshotId;
    this.sourceRevision = revision;
    this.confirmedRevision = result.revision;
    return result;
  }
}
