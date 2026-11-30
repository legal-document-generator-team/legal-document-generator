// D01 draft editing state for the HarmonyOS main flow.
// Pure logic: no HarmonyOS APIs, so it can be exercised by the local Node tests.

export type DraftSaveState = 'saved' | 'dirty' | 'saving' | 'conflict' | 'error';

export interface DraftSaveRequest {
  factText: string;
  expectedRevision: number;
}

export interface DraftSaveResult {
  revision: number;
  status: string;
}

// Implemented by the API client adapter; it must not retry writes automatically.
export interface DraftGateway {
  saveDraft(documentId: string, versionId: string, request: DraftSaveRequest): Promise<DraftSaveResult>;
}

export class DraftSaveFailure extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = 'DraftSaveFailure';
    this.status = status;
  }
}

// Serial save coordinator. Only a revision confirmed by the server marks text as saved;
// failures and conflicts keep the local text so the user can retry or merge.
export class DraftEditSession {
  private gateway: DraftGateway;
  private documentId: string;
  private versionId: string;
  private currentRevision: number;
  private textValue: string;
  private savedTextValue: string;
  private stateValue: DraftSaveState = 'saved';
  private lastErrorValue: string = '';
  private inFlight: Promise<void> | null = null;

  constructor(gateway: DraftGateway, documentId: string, versionId: string, revision: number, initialText: string) {
    this.gateway = gateway;
    this.documentId = documentId;
    this.versionId = versionId;
    this.currentRevision = revision;
    this.textValue = initialText;
    this.savedTextValue = initialText;
  }

  get text(): string {
    return this.textValue;
  }

  get savedText(): string {
    return this.savedTextValue;
  }

  get revision(): number {
    return this.currentRevision;
  }

  // Adopt a revision produced by a sibling write (for example the elements PATCH)
  // so the next draft save and validation use the current server revision.
  adoptRevision(revision: number): void {
    if (revision > this.currentRevision) {
      this.currentRevision = revision;
    }
  }

  get state(): DraftSaveState {
    return this.stateValue;
  }

  get lastError(): string {
    return this.lastErrorValue;
  }

  setText(text: string): void {
    this.textValue = text;
    if (this.stateValue === 'saving') {
      // Keep showing progress; the loop below picks the new text up after this commit.
      return;
    }
    this.stateValue = text === this.savedTextValue ? 'saved' : 'dirty';
  }

  canConfirm(): boolean {
    return this.stateValue === 'saved' && this.textValue === this.savedTextValue;
  }

  canGenerate(): boolean {
    return this.canConfirm();
  }

  async save(): Promise<void> {
    if (this.inFlight !== null) {
      return this.inFlight;
    }
    if (this.textValue === this.savedTextValue) {
      return;
    }
    const run: Promise<void> = this.runSaveLoop();
    this.inFlight = run;
    try {
      await run;
    } finally {
      this.inFlight = null;
    }
  }

  private async runSaveLoop(): Promise<void> {
    while (this.textValue !== this.savedTextValue) {
      const payload: string = this.textValue;
      this.stateValue = 'saving';
      try {
        const result: DraftSaveResult = await this.gateway.saveDraft(this.documentId, this.versionId, {
          factText: payload,
          expectedRevision: this.currentRevision
        });
        this.currentRevision = result.revision;
        this.savedTextValue = payload;
        this.lastErrorValue = '';
        this.stateValue = this.textValue === this.savedTextValue ? 'saved' : 'dirty';
      } catch (error) {
        this.stateValue = error instanceof DraftSaveFailure && error.status === 409 ? 'conflict' : 'error';
        this.lastErrorValue = error instanceof Error ? error.message : 'save failed';
        return;
      }
    }
  }
}
