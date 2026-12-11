// D01 main-flow orchestration without any ArkUI or HarmonyOS API.
// The page renders this model; the local Node tests exercise it directly.
// It wires the existing draft/validation/confirmation/generation components together
// and deliberately keeps the development fake backend replaceable.

import type {
  D01FlowDeps,
  DocumentDetail,
  DocumentSummary,
  FormField,
  ManualReviewGateway,
  RevisionResult,
  ReviewerSummary
} from './D01FlowContracts';
import { appendCaseFacts } from './CaseFactReview';
import type { FactReviewRow } from './CaseFactReview';
import { DraftEditSession } from './DraftEditSession';
import type { DraftSaveState } from './DraftEditSession';
import { DraftValidationGate } from './DraftValidationGate';
import type { ValidationIssue, ValidationState } from './DraftValidationGate';
import { ConfirmationCoordinator } from './ConfirmationCoordinator';
import { GenerationTaskTracker } from './GenerationTaskTracker';
import type { GenerationState } from './GenerationTaskTracker';
import { ElementReviewModel } from './ElementReviewModel';
import type { CandidateElement, ReviewedElement } from './ElementReviewModel';
import { SessionRestorer } from './SessionRestorer';
import type { SessionState } from './SessionRestorer';
import { describeFlow } from './MainFlowViewState';
import type { FlowViewState } from './MainFlowViewState';

export type FlowStep = 'login' | 'documents' | 'draft' | 'elements' | 'generating' | 'done';

export class D01FlowModel {
  private deps: D01FlowDeps;
  private restorer: SessionRestorer;
  private stepValue: FlowStep = 'login';
  private sessionStateValue: SessionState = 'unknown';
  private documentsValue: DocumentSummary[] = [];
  private currentValue: DocumentSummary | null = null;
  private draft: DraftEditSession | null = null;
  private validation: DraftValidationGate | null = null;
  private confirmation: ConfirmationCoordinator | null = null;
  private elementReview: ElementReviewModel | null = null;
  private tracker: GenerationTaskTracker | null = null;
  private reviewersValue: ReviewerSummary[] = [];
  private selectedReviewerIdValue: string = '';
  private snapshotIdValue: string = '';
  private reviewedBodyValue: string = '';
  private boundTemplateVersion: string = '';
  private formFieldsValue: FormField[] = [];
  private elementsDirty: boolean = false;
  private reviewTaskIdValue: string = '';
  private reviewReadbackRequired: boolean = false;

  constructor(deps: D01FlowDeps) {
    this.deps = deps;
    this.restorer = new SessionRestorer(deps.storage, deps.auth, deps.sessionContext);
  }

  get step(): FlowStep {
    return this.stepValue;
  }

  get sessionState(): SessionState {
    return this.sessionStateValue;
  }

  get documents(): DocumentSummary[] {
    return this.documentsValue.slice();
  }

  get currentDocument(): DocumentSummary | null {
    return this.currentValue;
  }

  get draftText(): string {
    return this.draft === null ? '' : this.draft.text;
  }

  get draftState(): DraftSaveState {
    return this.draft === null ? 'saved' : this.draft.state;
  }

  get draftError(): string {
    return this.draft === null ? '' : this.draft.lastError;
  }

  get elements(): ReviewedElement[] {
    const result: ReviewedElement[] = [];
    if (this.elementReview === null) {
      return result;
    }
    for (const item of this.elementReview.elements) {
      result.push({
        code: item.code,
        value: item.value,
        sourceKind: item.sourceKind,
        pending: item.pending
      });
    }
    return result;
  }

  get pendingCodes(): string[] {
    return this.elementReview === null ? [] : this.elementReview.pendingCodes();
  }

  get validationState(): ValidationState {
    return this.validation === null ? 'unchecked' : this.validation.state;
  }

  get issues(): ValidationIssue[] {
    const result: ValidationIssue[] = [];
    if (this.validation === null) {
      return result;
    }
    for (const issue of this.validation.issues) {
      result.push({ code: issue.code, kind: issue.kind, message: issue.message });
    }
    return result;
  }

  get validationError(): string {
    return this.validation === null ? '' : this.validation.lastError;
  }

  get previewRevision(): number {
    return this.draft?.revision ?? 0;
  }

  get reviewedBody(): string {
    return this.reviewedBodyValue;
  }

  get previewTaskId(): string {
    return this.tracker?.taskId ?? '';
  }

  get snapshotId(): string {
    return this.snapshotIdValue;
  }

  get formFields(): FormField[] {
    return this.formFieldsValue.slice();
  }

  get reviewTaskId(): string {
    return this.reviewTaskIdValue;
  }

  get needsReviewReadback(): boolean {
    return this.reviewReadbackRequired;
  }

  get reviewers(): ReviewerSummary[] {
    return this.reviewersValue.slice();
  }

  get selectedReviewerId(): string {
    return this.selectedReviewerIdValue;
  }

  get generationState(): GenerationState {
    return this.tracker === null ? 'idle' : this.tracker.state;
  }

  get generationFailureCode(): string {
    return this.tracker === null ? '' : this.tracker.failureCode;
  }

  get canSave(): boolean {
    return this.draft !== null && this.draft.state !== 'saving';
  }

  get canExtract(): boolean {
    return this.draft !== null;
  }

  get canValidate(): boolean {
    return this.draft !== null && this.draft.canConfirm() && this.elementReview !== null;
  }

  get canConfirm(): boolean {
    return !this.elementsDirty && this.validation !== null && this.validation.canConfirm();
  }

  get canGenerate(): boolean {
    if (this.reviewReadbackRequired || this.snapshotIdValue === '' || this.selectedReviewerIdValue === '') {
      return false;
    }
    return this.tracker === null || this.tracker.state === 'idle' || this.tracker.canRetry();
  }

  get canSubmitReview(): boolean {
    return this.deps.manualReview !== undefined && this.canGenerate;
  }

  get canRetry(): boolean {
    return this.tracker !== null && this.tracker.canRetry();
  }

  get canRefreshGeneration(): boolean {
    return this.tracker !== null &&
      (this.tracker.state === 'queued' || this.tracker.state === 'running');
  }

  flowView(): FlowViewState {
    return describeFlow({
      session: this.sessionStateValue,
      draft: this.draft === null ? 'saved' : this.draft.state,
      validation: this.validation === null ? 'unchecked' : this.validation.state,
      generation: this.tracker === null ? 'idle' : this.tracker.state
    });
  }

  async restore(): Promise<void> {
    const state: SessionState = await this.restorer.restore();
    this.sessionStateValue = state;
    if (state === 'authenticated') {
      this.stepValue = 'documents';
      await this.loadDocuments();
      return;
    }
    this.stepValue = 'login';
  }

  async login(loginName: string, password: string): Promise<void> {
    const result = await this.deps.auth.login(loginName, password);
    await this.deps.storage.write(result.accessToken);
    this.deps.sessionContext.setToken(result.accessToken);
    this.sessionStateValue = 'authenticated';
    this.stepValue = 'documents';
    await this.loadDocuments();
  }

  async logout(): Promise<void> {
    await this.restorer.logout();
    this.resetFlow();
    this.sessionStateValue = 'anonymous';
    this.stepValue = 'login';
  }

  async refreshDocuments(): Promise<void> {
    await this.loadDocuments();
  }

  async clearExpiredSession(): Promise<boolean> {
    if (this.sessionStateValue !== 'authenticated' || this.deps.sessionContext.getToken() !== '') return false;
    this.resetFlow();
    this.sessionStateValue = 'anonymous';
    this.stepValue = 'login';
    await this.restorer.onUnauthorized();
    return true;
  }

  async createDocument(templateVersionId: string = this.deps.templateVersionId, title?: string,
    documentType?: string): Promise<void> {
    const created: DocumentSummary = await this.deps.documents.createDocument(templateVersionId, title, documentType);
    this.documentsValue = [created, ...this.documentsValue];
    await this.openDocument(created.documentId, created.versionId);
  }

  removeDeletedDocument(documentId: string): void {
    this.documentsValue = this.documentsValue.filter((item: DocumentSummary) => item.documentId !== documentId);
    if (this.currentValue?.documentId === documentId) this.backToDocuments();
  }

  async openDocument(documentId: string, versionId: string): Promise<void> {
    const summary: DocumentSummary | null = this.findDocument(documentId);
    if (summary === null) {
      throw new Error('未找到该文书');
    }
    const detail: DocumentDetail = await this.deps.documents.loadDocument(documentId, versionId);
    const selected: DocumentSummary = {
      documentId: documentId, versionId: versionId, versionNo: detail.versionNo ?? summary.versionNo,
      revision: detail.revision, status: detail.status ?? summary.status, label: summary.label,
      title: summary.title, createdAt: summary.createdAt, documentType: summary.documentType, canEdit: summary.canEdit, canGenerate: summary.canGenerate,
      canExport: summary.canExport, canManageGrants: summary.canManageGrants, canDelete: summary.canDelete,
      courtForm: summary.documentType === 'D01' && detail.courtForm === true
    };
    this.currentValue = selected;
    this.reviewedBodyValue = detail.body ?? '';
    this.draft = new DraftEditSession(this.deps.draft, documentId, versionId,
      detail.revision, detail.factText);
    this.elementReview = new ElementReviewModel(detail.elements);
    this.boundTemplateVersion = detail.templateVersionId ?? '';
    this.formFieldsValue = [];
    this.elementsDirty = false;
    this.reviewTaskIdValue = detail.reviewTaskId ?? '';
    this.reviewReadbackRequired = false;
    this.validation = this.newValidationGate(documentId, versionId);
    this.confirmation = this.newConfirmationCoordinator(documentId, versionId);
    this.tracker = null;
    this.snapshotIdValue = '';
    this.reviewersValue = [];
    this.selectedReviewerIdValue = '';
    if (selected.status === 'PENDING_REVIEW' || selected.status === 'APPROVED' || selected.status === 'REJECTED') {
      this.stepValue = 'done';
    } else if (selected.courtForm === true) {
      this.stepValue = 'draft';
    } else if (selected.status === 'CONFIRMED' && detail.currentSnapshotId !== undefined) {
      this.snapshotIdValue = detail.currentSnapshotId;
      this.stepValue = 'elements';
      if (detail.activeGenerationTaskId !== undefined) {
        this.tracker = this.newGenerationTracker();
        this.tracker.resume(detail.activeGenerationTaskId);
        this.stepValue = 'generating';
      } else if (selected.canGenerate !== false) {
        await this.loadReviewers();
      }
    } else {
      this.stepValue = 'draft';
    }
  }

  editText(text: string): void {
    if (this.draft === null) {
      return;
    }
    this.draft.setText(text);
  }

  async saveDraft(): Promise<void> {
    if (this.draft === null) {
      throw new Error('尚未打开文书');
    }
    await this.draft.save();
    if (this.draft.state === 'conflict') {
      throw new Error('保存冲突：请重新读取最新版本后再合并');
    }
    if (this.draft.state === 'error') {
      throw new Error(this.draft.lastError === '' ? '保存失败' : this.draft.lastError);
    }
  }

  get caseRevision(): number {
    return this.draft?.revision ?? -1;
  }

  async caseFields(): Promise<FormField[]> {
    if (this.currentValue === null) return [];
    return this.readBoundForm(this.currentValue);
  }

  async adoptCaseRows(revision: number, rows: FactReviewRow[]): Promise<void> {
    const current = this.currentValue;
    const draft = this.draft;
    if (current === null || draft === null || revision !== draft.revision || !draft.canConfirm()) {
      throw new Error('草稿内容已变动，请重新提取后核对。');
    }
    const fields = await this.readBoundForm(current);
    const originals = this.elements;
    const candidates: CandidateElement[] = [];
    for (const field of fields) {
      const original = originals.find((item: ReviewedElement): boolean => item.code === field.code);
      const additions = rows.filter((item: FactReviewRow): boolean =>
        item.path === field.code && item.action === 'supplement').map((item: FactReviewRow): string => item.value);
      const matching = rows.filter((item: FactReviewRow): boolean => item.path === field.code &&
        (item.action === 'apply' || item.action === 'choice' || item.action === 'derived'));
      const value = original?.value ?? '';
      const replacement = value.trim() === '' && matching.length === 1 ? matching[0].value : value;
      const finalValue = appendCaseFacts(replacement, additions);
      if (additions.length > 0 && finalValue.length > 12000) {
        throw new Error('补充事实超过该栏长度，请少选几条后再保存。');
      }
      candidates.push({ code: field.code, value: finalValue,
        source: { kind: value.trim() === '' && finalValue !== value ? 'INPUT' : original?.sourceKind ?? 'UNKNOWN' },
        pending: finalValue !== value ? false : original?.pending ?? field.required });
    }
    const reviewed = new ElementReviewModel(candidates);
    const saved = await this.deps.documents.saveElements(current.documentId, current.versionId, reviewed.snapshot(), revision);
    draft.adoptRevision(saved.revision);
    this.elementReview = reviewed;
    this.formFieldsValue = fields;
    this.elementsDirty = false;
    this.validation = this.newValidationGate(current.documentId, current.versionId);
    this.confirmation = this.newConfirmationCoordinator(current.documentId, current.versionId);
    this.tracker = null;
    this.snapshotIdValue = '';
    this.reviewersValue = [];
    this.selectedReviewerIdValue = '';
    this.stepValue = 'elements';
  }

  async extract(): Promise<void> {
    if (this.currentValue === null || this.draft === null) {
      throw new Error('尚未打开文书');
    }
    if (!this.draft.canConfirm()) {
      await this.saveDraft();
    }
    const current = this.currentValue;
    const contract = current.documentType === 'D09' || current.documentType === 'D10';
    const fields = contract ? await this.readBoundForm(current) : [];
    const candidates = await this.deps.documents.extractElements(
      current.documentId, current.versionId, this.draft.revision, this.deps.idempotencyKey());
    this.elementReview = new ElementReviewModel(candidates);
    this.formFieldsValue = fields;
    this.elementsDirty = true;
    this.validation = this.newValidationGate(this.currentValue.documentId, this.currentValue.versionId);
    this.confirmation = this.newConfirmationCoordinator(
      this.currentValue.documentId, this.currentValue.versionId);
    this.tracker = null;
    this.snapshotIdValue = '';
    this.reviewersValue = [];
    this.selectedReviewerIdValue = '';
    this.stepValue = 'elements';
  }

  resumeElementReview(): void {
    if (this.stepValue === 'draft' && this.isDraftSaved() && this.elements.length > 0) {
      this.stepValue = 'elements';
    }
  }

  async openManualForm(): Promise<void> {
    const current = this.currentValue;
    if (current === null || this.draft === null) {
      throw new Error('当前文书不支持手工录入');
    }
    if (!this.draft.canConfirm()) await this.saveDraft();
    const fields = await this.readBoundForm(current);
    const saved = this.elements;
    const candidates: CandidateElement[] = [];
    for (const field of fields) {
      const item = saved.find((element: ReviewedElement) => element.code === field.code);
      if (item === undefined) {
        candidates.push({ code: field.code, value: '', source: { kind: 'UNKNOWN' }, pending: field.required });
      } else {
        candidates.push({ code: item.code, value: item.value, source: { kind: item.sourceKind }, pending: item.pending });
      }
    }
    this.formFieldsValue = fields;
    this.elementReview = new ElementReviewModel(candidates);
    this.stepValue = 'elements';
  }

  private async readBoundForm(current: DocumentSummary): Promise<FormField[]> {
    const review = this.deps.manualReview;
    if (review === undefined) throw new Error('当前文书不支持模板表单');
    const form = await review.readFormFields(current.documentId, current.versionId);
    if (this.boundTemplateVersion === '' || form.templateVersionId !== this.boundTemplateVersion ||
      form.fields.length === 0) {
      throw new Error('模板字段与当前版本不符，请重新打开文书');
    }
    return form.fields;
  }

  setElement(code: string, value: string): void {
    if (this.elementReview === null) {
      return;
    }
    const previous = this.elementReview.elements.find((item: ReviewedElement) => item.code === code);
    if (previous?.value === value) return;
    this.elementReview.setValue(code, value);
    this.elementsDirty = true;
    if (this.currentValue !== null && this.validation?.state !== 'unchecked') {
      this.validation = this.newValidationGate(this.currentValue.documentId, this.currentValue.versionId);
    }
  }

  async saveElements(): Promise<void> {
    if (this.currentValue === null || this.draft === null || this.elementReview === null) {
      throw new Error('尚未打开文书');
    }
    if (!this.elementsDirty) return;
    const result: RevisionResult = await this.deps.documents.saveElements(
      this.currentValue.documentId,
      this.currentValue.versionId,
      this.elementReview.snapshot(),
      this.draft.revision
    );
    this.draft.adoptRevision(result.revision);
    this.elementsDirty = false;
    // Changed elements invalidate any earlier validation or confirmation.
    this.validation = this.newValidationGate(this.currentValue.documentId, this.currentValue.versionId);
    this.confirmation = this.newConfirmationCoordinator(
      this.currentValue.documentId, this.currentValue.versionId);
    this.snapshotIdValue = '';
    this.reviewersValue = [];
    this.selectedReviewerIdValue = '';
    this.tracker = null;
  }

  async validate(): Promise<void> {
    if (this.validation === null) {
      throw new Error('尚未打开文书');
    }
    // Elements are part of the saved draft; save them before checking so the
    // validation result is bound to the revision that confirmation will use.
    await this.saveElements();
    await this.validation.validate();
    if (this.validation.state !== 'valid') {
      throw new Error('校验未通过：请处理缺项或冲突后重试');
    }
  }

  async confirm(): Promise<void> {
    if (this.confirmation === null) {
      throw new Error('尚未打开文书');
    }
    if (!this.confirmation.canReuseSnapshot() && !this.canConfirm) {
      throw new Error('请先完成并通过校验');
    }
    const result = await this.confirmation.confirm();
    this.draft?.adoptRevision(result.revision);
    this.snapshotIdValue = result.snapshotId;
    if (this.currentValue?.canGenerate !== false) await this.loadReviewers();
    this.stepValue = 'elements';
  }

  selectReviewer(reviewerId: string): void {
    this.selectedReviewerIdValue = reviewerId;
  }

  async submitReview(): Promise<void> {
    const current = this.currentValue;
    const review: ManualReviewGateway | undefined = this.deps.manualReview;
    if (!this.canSubmitReview || review === undefined || current === null || this.draft === null) {
      throw new Error('请先确认要素并选择审核人');
    }
    const reviewer = this.selectedReviewerIdValue;
    const requestRevision = this.draft.revision;
    try {
      const result = await review.submitForReview(current.documentId, current.versionId, {
        expectedRevision: requestRevision, snapshotId: this.snapshotIdValue, reviewerId: reviewer
      });
      this.reviewTaskIdValue = result.reviewTaskId;
      current.status = result.status;
      current.revision = result.revision;
      this.draft.adoptRevision(result.revision);
      this.stepValue = 'done';
    } catch (error) {
      this.reviewReadbackRequired = true;
      try {
        // Read the committed version and its frozen review task before permitting a retry.
        await this.openDocument(current.documentId, current.versionId);
      } catch (_) {
        this.reviewReadbackRequired = true;
        throw new Error('暂时无法核对送审结果，请先刷新文书状态');
      }
      if (this.stepValue === 'done' && this.reviewTaskIdValue !== '') {
        throw new Error('版本已进入审核流程，请核对待审任务和审核人');
      }
      this.selectReviewer(this.reviewersValue.some((item: ReviewerSummary) => item.reviewerId === reviewer)
        ? reviewer : '');
      if (error instanceof Error) throw error;
      throw new Error('送审失败，请核对文书状态和审核人');
    }
  }

  async generate(): Promise<void> {
    if (this.currentValue === null || this.snapshotIdValue === '' ||
      this.selectedReviewerIdValue === '') {
      throw new Error('请先确认要素并选择审核人');
    }
    if (this.tracker === null) {
      this.tracker = this.newGenerationTracker();
    }
    await this.tracker.submit(this.selectedReviewerIdValue, this.deps.idempotencyKey());
    this.stepValue = 'generating';
  }

  async pollGeneration(): Promise<void> {
    if (this.tracker === null) {
      throw new Error('尚未提交生成任务');
    }
    await this.tracker.refresh();
    if (this.tracker.state === 'succeeded') {
      if (this.currentValue !== null) this.currentValue.status = 'PENDING_REVIEW';
      this.stepValue = 'done';
    } else if (this.tracker.canRetry() && this.currentValue?.canGenerate !== false && this.reviewersValue.length === 0) {
      await this.loadReviewers();
    }
  }

  async retryGeneration(): Promise<void> {
    if (this.tracker === null) {
      throw new Error('尚未提交生成任务');
    }
    if (this.selectedReviewerIdValue === '') throw new Error('请先选择审核人');
    await this.tracker.retry(this.selectedReviewerIdValue, this.deps.idempotencyKey());
    this.stepValue = 'generating';
  }

  backToDocuments(): void {
    this.currentValue = null;
    this.draft = null;
    this.validation = null;
    this.confirmation = null;
    this.elementReview = null;
    this.tracker = null;
    this.reviewersValue = [];
    this.selectedReviewerIdValue = '';
    this.snapshotIdValue = '';
    this.formFieldsValue = [];
    this.elementsDirty = false;
    this.reviewTaskIdValue = '';
    this.reviewReadbackRequired = false;
    this.stepValue = 'documents';
  }

  private async loadDocuments(): Promise<void> {
    this.documentsValue = await this.deps.documents.listDocuments();
  }

  async loadReviewers(): Promise<void> {
    if (this.currentValue === null) {
      return;
    }
    this.reviewersValue = await this.deps.documents.listReviewers(
      this.currentValue.documentId, this.currentValue.versionId);
    if (!this.reviewersValue.some((reviewer: ReviewerSummary) => reviewer.reviewerId === this.selectedReviewerIdValue)) {
      this.selectedReviewerIdValue = '';
    }
  }

  private newGenerationTracker(): GenerationTaskTracker {
    const document = this.currentValue;
    if (document === null) throw new Error('尚未打开文书');
    return new GenerationTaskTracker(this.deps.generation, document.documentId, document.versionId,
      this.snapshotIdValue, () => this.snapshotIdValue !== '', this.draft?.revision);
  }

  private newValidationGate(documentId: string, versionId: string): DraftValidationGate {
    return new DraftValidationGate(this.deps.validation, documentId, versionId,
      () => this.currentRevision(), () => this.isDraftSaved());
  }

  private newConfirmationCoordinator(documentId: string,
    versionId: string): ConfirmationCoordinator {
    return new ConfirmationCoordinator(this.deps.confirmation, documentId, versionId,
      () => this.currentRevision(), () => this.isDraftSaved(),
      () => this.isValidationPassing());
  }

  private currentRevision(): number {
    return this.draft === null ? 0 : this.draft.revision;
  }

  private isDraftSaved(): boolean {
    return this.draft !== null && this.draft.canConfirm();
  }

  private isValidationPassing(): boolean {
    return this.validation !== null && this.validation.canConfirm();
  }

  private findDocument(documentId: string): DocumentSummary | null {
    for (const document of this.documentsValue) {
      if (document.documentId === documentId) {
        return document;
      }
    }
    return null;
  }

  private resetFlow(): void {
    this.documentsValue = [];
    this.currentValue = null;
    this.draft = null;
    this.validation = null;
    this.confirmation = null;
    this.elementReview = null;
    this.tracker = null;
    this.reviewersValue = [];
    this.selectedReviewerIdValue = '';
    this.snapshotIdValue = '';
    this.formFieldsValue = [];
    this.elementsDirty = false;
    this.reviewTaskIdValue = '';
    this.reviewReadbackRequired = false;
  }
}
