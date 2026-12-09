import { util } from '@kit.ArkTS';
import { ApiFailure, DocumentApi } from '../../common/main/DocumentApi';
import type { CourtCoverage, CourtField, CourtFieldGap, CourtInput } from '../../common/main/DocumentApi';
import { GenerationPreviewEditor } from './GenerationPreviewEditor';
import { D01CourtLedgerPanel } from './D01CourtLedgerPanel';
import { adoptCourtLedger, courtLedgerReview, selectCourtLedgerConflict } from '../../common/main/CourtLedgerReview';
import type { CourtLedgerReviewView } from '../../common/main/CourtLedgerReview';
import { appliesToCourtField, CourtDateInputError, courtFieldPath, courtFieldReuse, courtRows, encodeCourtFields,
  showsCourtField } from '../../common/main/CourtFormDraft';
import { adoptCourtPrefill, courtFactReview, courtGapReview, initiallySelectedCourtPrefill } from '../../common/main/CourtFormPrefill';
import type { CourtPrefill } from '../../common/main/CourtFormPrefill';
import { DraftSaveFailure } from '../../common/main/DraftEditSession';
import { canShareLoanAmount, compactDetail, compactSection, compactTotalSuggestion, INTEREST_REQUESTED,
  LOAN_AMOUNTS, samePartyRoles } from '../../common/main/CourtCompactForm';

interface CourtGroup {
  path: string;
  label: string;
  repeat: boolean;
  defaultRows: number;
}

const GROUPS: CourtGroup[] = [
  { path: 'parties', label: '当事人与代理设置', repeat: false, defaultRows: 0 },
  { path: 'parties.plaintiff', label: '原告', repeat: true, defaultRows: 1 },
  { path: 'parties.defendant', label: '被告', repeat: true, defaultRows: 1 },
  { path: 'parties.thirdParty', label: '第三人', repeat: true, defaultRows: 0 },
  { path: 'parties.agents', label: '委托诉讼代理人', repeat: true, defaultRows: 0 },
  { path: 'claims', label: '诉讼请求', repeat: false, defaultRows: 0 },
  { path: 'jurisdiction', label: '约定管辖', repeat: false, defaultRows: 0 },
  { path: 'preservation', label: '诉前保全', repeat: false, defaultRows: 0 },
  { path: 'facts', label: '事实与理由及证据', repeat: false, defaultRows: 0 },
  { path: 'mediation', label: '调解意愿', repeat: false, defaultRows: 0 },
  { path: 'signatures', label: '署名与日期', repeat: true, defaultRows: 1 }
];

interface PrincipalChoice {
  id: string;
  text: string;
}

interface CourtSection {
  id: string;
  label: string;
}

const SECTIONS: CourtSection[] = [
  { id: 'parties', label: '当事人' }, { id: 'facts', label: '借款与还款' },
  { id: 'claims', label: '诉讼请求' }, { id: 'signatures', label: '署名' }
];
const FACT_DETAILS: CourtSection[] = [
  { id: 'agreement', label: '借款约定' }, { id: 'repayment', label: '还款与逾期' },
  { id: 'security', label: '担保与登记' }, { id: 'evidence', label: '其他事实与证据' }
];
const FACT_GROUP: CourtGroup = { path: 'facts', label: '借款与还款', repeat: false, defaultRows: 0 };
const CLAIM_GROUP: CourtGroup = { path: 'claims', label: '诉讼请求', repeat: false, defaultRows: 0 };

const ACTION_COLOR: string = '#234C40';
const PREFILL_POLL_DELAY: number = 2000;
const PREFILL_AUTO_POLLS: number = 120;

@Component
export struct D01CourtFormEditor {
  api: DocumentApi | null = null;
  documentId: string = '';
  versionId: string = '';
  canEdit: boolean = false;
  canGenerate: boolean = false;
  compactAvailable: boolean = false;
  copyCompact: (revision: number) => void = () => {};
  submitted: () => void = () => {};
  onUnauthorized: () => void = () => {};
  onDraftState: (busy: boolean, unsaved: boolean) => void = () => {};
  onStageChanged: () => void = () => {};
  onLocateIssue: (path: string) => void = () => {};

  @State private fields: CourtField[] = [];
  @State private inputs: CourtInput[] = [];
  @State @Watch('reportDraftState') private busy: boolean = false;
  @State private ready: boolean = false;
  @State private message: string = '';
  @State private problems: string[] = [];
  @State private dateErrorPath: string = '';
  @State private activeGroup: string = '';
  @State private currentSection: string = 'parties';
  @State private issueTarget: string = '';
  @State private compact: boolean = false;
  @State private sharedLoan: boolean = false;
  @State private expandedGroups: string[] = [];
  @State private revision: number = 0;
  @State private snapshot: string = '';
  @State @Watch('reportDraftState') private dirty: boolean = false;
  @State private generationTask: string = '';
  @State private previewBusy: boolean = false;
  @State @Watch('reportDraftState') private factText: string = '';
  @State @Watch('reportDraftState') private savedFactText: string = '';
  @State @Watch('stageChanged') private stage: string = 'form';
  @State private exampleOpen: boolean = false;
  @State private savingDescription: boolean = false;
  @State private extractionTask: string = '';
  @State private candidates: CourtPrefill[] = [];
  @State private ledgerView: CourtLedgerReviewView | null = null;
  @State private selected: string[] = [];
  @State private coverageGaps: CourtCoverage[] = [];
  @State private fieldQuestions: CourtFieldGap[] = [];
  @State private extractionComplete: boolean = true;
  private extractionKey: string = '';
  private extractionRevision: number = -1;
  private pollsLeft: number = 0;
  private pollTimer: number = -1;
  private saveTimer: number = -1;
  private locateTimer: number = -1;
  private visible: boolean = false;

  aboutToAppear(): void {
    this.visible = true;
    this.load();
  }

  aboutToDisappear(): void {
    this.visible = false;
    this.clearTimers();
    clearTimeout(this.locateTimer);
    this.onDraftState(false, false);
  }

  private reportDraftState(): void {
    if (this.visible) this.onDraftState(this.busy || this.previewBusy, this.dirty || this.factText !== this.savedFactText);
  }

  private stageChanged(): void {
    this.onStageChanged();
  }

  private async act(action: () => Promise<void>): Promise<void> {
    if (this.busy) return;
    this.busy = true;
    this.message = '';
    this.dateErrorPath = '';
    try {
      await action();
    } catch (error) {
      if (error instanceof ApiFailure && error.status === 401) this.onUnauthorized();
      if (error instanceof CourtDateInputError) {
        this.dateErrorPath = error.path;
        this.message = error.message;
        if (!this.problems.includes(error.path)) this.problems = this.problems.concat(error.path);
        this.openIssue(error.path);
      } else if ((error instanceof ApiFailure || error instanceof DraftSaveFailure) && error.status === 409) {
        this.message = '服务器上的草稿已更新。本页输入已保留，请核对最新草稿后再合并。';
      } else {
        this.message = error instanceof Error ? error.message : '当前操作失败';
      }
    } finally {
      this.busy = false;
    }
  }

  private async load(): Promise<void> {
    await this.act(async () => {
      if (this.api === null) return;
      const version = await this.api.readVersion(this.documentId, this.versionId);
      if (version.status !== 'DRAFT' && version.status !== 'CONFIRMED') {
        this.submitted();
        return;
      }
      this.generationTask = version.activeGenerationTaskId ?? '';
      this.factText = version.factText ?? '';
      this.savedFactText = this.factText;
      const form = await this.api.courtFormFields(this.documentId, this.versionId);
      this.fields = form.fields;
      this.compact = form.fields.some((field: CourtField) => field.path === INTEREST_REQUESTED);
      this.inputs = form.inputs;
      this.revision = version.revision;
      this.snapshot = version.currentSnapshotId ?? '';
      const hasFields = form.inputs.some((input: CourtInput): boolean => input.value.trim() !== '' &&
        !input.path.endsWith('.id') && !(input.path.endsWith('.kind') && input.value === 'natural'));
      this.stage = this.canDescribe() && !hasFields ? 'describe' : 'form';
      for (const group of GROUPS) {
        if (group.repeat && group.defaultRows > 0 && this.rows(group.path).length === 0) this.addRow(group.path);
      }
      this.dirty = false;
      this.ready = this.fields.length > 0;
    });
  }

  private canDescribe(): boolean {
    return this.canEdit && this.canGenerate && this.snapshot === '' && this.generationTask === '';
  }

  private clearTimers(): void {
    clearTimeout(this.saveTimer);
    clearTimeout(this.pollTimer);
  }

  private editDescription(value: string): void {
    this.factText = value;
    this.message = '';
    this.candidates = [];
    this.ledgerView = null;
    this.selected = [];
    this.coverageGaps = [];
    this.fieldQuestions = [];
    this.extractionComplete = true;
    this.extractionTask = '';
    this.extractionKey = '';
    clearTimeout(this.pollTimer);
    clearTimeout(this.saveTimer);
    this.saveTimer = setTimeout(() => {
      if (this.visible && this.stage === 'describe' && !this.busy) {
        this.act(async () => { await this.saveDescription(); });
      }
    }, 800);
  }

  private async saveDescription(): Promise<void> {
    if (this.api === null || this.factText === this.savedFactText) return;
    this.savingDescription = true;
    const text = this.factText;
    try {
      const saved = await this.api.patchDraft(this.documentId, this.versionId, { factText: text }, this.revision);
      this.revision = saved.revision;
      this.savedFactText = text;
      if (saved.status !== 'CONFIRMED') this.snapshot = '';
    } finally {
      this.savingDescription = false;
    }
  }

  private openForm(): void {
    this.clearTimers();
    this.stage = 'form';
    if (this.factText !== this.savedFactText) {
      this.act(async () => { await this.saveDescription(); });
    }
  }

  private async extract(resume: boolean): Promise<void> {
    clearTimeout(this.saveTimer);
    clearTimeout(this.pollTimer);
    if (!resume && this.extractionComplete &&
      (this.ledgerView !== null || this.candidates.length > 0 || this.fieldQuestions.length > 0) &&
      this.extractionRevision === this.revision &&
      this.factText === this.savedFactText) {
      this.stage = 'review';
      return;
    }
    if (!resume) this.pollsLeft = PREFILL_AUTO_POLLS;
    await this.act(async () => {
      const api = this.api;
      if (api === null) return;
      await this.saveDescription();
      if (this.extractionRevision !== this.revision) {
        this.extractionTask = '';
        this.extractionKey = '';
      }
      if (this.extractionTask === '') {
        if (resume) return;
        this.extractionRevision = this.revision;
        if (this.extractionKey === '') this.extractionKey = util.generateRandomUUID(true);
        this.extractionTask = await api.createExtractionTask(
          this.documentId, this.versionId, this.revision, this.extractionKey);
      }
      try {
        const review = await api.getCourtExtractionReview(this.extractionTask, this.revision);
        if (!this.visible || this.stage !== 'describe') return;
        if (review === null) {
          this.message = this.pollsLeft > 0 ? '正在摘录、查漏并匹配表单…' : '提取仍在运行，可继续查询或直接填写。';
          if (this.pollsLeft > 0) {
            this.pollsLeft--;
            this.pollTimer = setTimeout(() => {
              if (this.visible && this.stage === 'describe') this.extract(true);
            }, PREFILL_POLL_DELAY);
          }
          return;
        }
        this.extractionComplete = review.complete;
        this.coverageGaps = review.coverage.filter((item: CourtCoverage): boolean => item.status === 'PENDING');
        if (review.ledger !== undefined) {
          this.ledgerView = courtLedgerReview(this.fields, this.inputs, this.savedFactText, review);
          this.candidates = [];
          this.fieldQuestions = [];
          this.selected = this.ledgerView.selected;
        } else {
          this.ledgerView = null;
          this.candidates = courtFactReview(this.fields, this.inputs, this.savedFactText, review.candidates,
            review.facts, review.complete, review.derived);
          const gaps = courtGapReview(this.fields, this.inputs, review.complete ? review.gaps : []);
          this.fieldQuestions = gaps.questions;
          this.candidates = this.candidates.concat(gaps.defaults);
          this.selected = initiallySelectedCourtPrefill(this.candidates);
        }
        if (this.ledgerView !== null || this.candidates.length > 0 ||
          this.fieldQuestions.length > 0 || !this.extractionComplete) {
          this.stage = 'review';
        } else {
          this.message = '没有找到可核对的原文摘录，可补充案情或直接填写。';
        }
      } catch (error) {
        if (error instanceof ApiFailure && error.status === 200) {
          this.message = error.code === 'TEMPLATE_DIGEST_MISMATCH' ? error.message : '提取结果不可用，可重试或直接填写。';
        } else {
          if (error instanceof Error) throw error;
          throw new Error('暂时无法读取提取结果');
        }
      }
      this.extractionTask = '';
      this.extractionKey = '';
    });
  }

  private async adoptCandidates(): Promise<void> {
    await this.act(async () => {
      if (this.api === null || this.revision !== this.extractionRevision) {
        this.message = '草稿内容已变动，请重新提取后核对。';
        return;
      }
      const updated = this.ledgerView === null ?
        adoptCourtPrefill(this.inputs, this.candidates, this.selected, this.fields) :
        adoptCourtLedger(this.inputs, this.ledgerView, this.selected, this.fields);
      if ((updated.find((item: CourtInput): boolean => item.path === 'facts.otherMatters')?.value.length ?? 0) > 12000) {
        this.message = '补充事实超过该栏长度，请少选几条后再保存。';
        return;
      }
      const saved = await this.api.saveCourtFields(this.documentId, this.versionId, this.revision,
        encodeCourtFields(this.fields, updated));
      this.inputs = updated;
      this.revision = saved.revision;
      if (saved.status !== 'CONFIRMED') this.snapshot = '';
      this.dirty = false;
      this.candidates = [];
      this.ledgerView = null;
      this.selected = [];
      this.stage = 'form';
      this.message = '所选信息已保存。';
      const valid = await this.checkForm(this.api);
      this.message = valid ? '所选信息已保存，可校验并确认。' : '所选信息已保存，请补齐需核对项。';
    });
  }

  private toggleCandidate(path: string, checked: boolean): void {
    this.selected = this.selected.filter((item: string): boolean => item !== path);
    if (checked) this.selected = this.selected.concat(path);
  }

  private read(path: string): string {
    return this.inputs.find((input: CourtInput) => input.path === path)?.value ?? '';
  }

  private change(path: string, value: string): void {
    if (this.previewBusy || this.generationTask !== '') return;
    this.inputs = this.inputs.filter((input: CourtInput) => input.path !== path).concat([{ path, value }]);
    this.dirty = true;
    this.problems = this.problems.filter((problem: string): boolean => problem !== path);
    if (this.dateErrorPath === path) {
      this.dateErrorPath = '';
      this.message = '';
    }
  }

  private canChangeFields(): boolean {
    return this.canEdit && !this.busy && !this.previewBusy && this.generationTask === '';
  }

  private reuseField(path: string): void {
    if (!this.canChangeFields()) return;
    const reuse = courtFieldReuse(path, this.inputs);
    if (reuse !== undefined) this.change(path, reuse.value);
  }

  private changeField(group: CourtGroup, field: CourtField, path: string, value: string): void {
    if (this.compact && path === INTEREST_REQUESTED && value === '否' && this.hasInterestDetails()) {
      this.getUIContext().showAlertDialog({
        title: '清除本稿的利息明细？',
        message: '选择不主张利息会清除当前精简稿的利息金额、日期和计算方式。',
        primaryButton: { value: '返回核对', action: () => {} },
        secondaryButton: { value: '清除并继续', action: () => {
          this.inputs = this.inputs.filter((input: CourtInput) =>
            !input.path.startsWith('claims.interest.') || input.path === INTEREST_REQUESTED);
          this.problems = this.problems.filter((problem: string) => !problem.startsWith('claims.interest.'));
          this.change(path, value);
        } }
      });
      return;
    }
    if (this.sharedLoan && path === LOAN_AMOUNTS[0]) {
      this.setLoanAmount(value);
      return;
    }
    if (!field.required && value.trim() === '' && !this.expandedGroups.includes(group.path)) {
      this.expandedGroups = this.expandedGroups.concat(group.path);
    }
    this.change(path, value);
  }

  private toggle(group: CourtGroup, field: CourtField, path: string, option: string, checked: boolean): void {
    const retained = this.read(path).split('\n').filter((value: string) => value !== '' && value !== option);
    if (checked) retained.push(option);
    this.changeField(group, field, path, retained.join('\n'));
  }

  private rows(path: string): number[] {
    return courtRows(path, this.inputs);
  }

  private groupFields(group: CourtGroup): CourtField[] {
    return this.fields.filter((field: CourtField): boolean => group.repeat
      ? field.path.startsWith(group.path + '.*.') && !field.path.endsWith('.id')
      : field.path.startsWith(group.path + '.') && !field.path.includes('.*.'));
  }

  private visibleFields(group: CourtGroup, row: number): CourtField[] {
    const expanded = this.expandedGroups.includes(group.path);
    return this.groupFields(group).filter((field: CourtField): boolean =>
      showsCourtField(field, row, this.inputs, this.fields, expanded) &&
      (!this.compact || expanded || !field.path.endsWith('.*.kind') ||
        this.read(courtFieldPath(field.path, row)) !== 'natural' ||
        this.problems.includes(courtFieldPath(field.path, row))));
  }

  private hasOptionalFields(group: CourtGroup): boolean {
    const rows = group.repeat ? this.rows(group.path) : [0];
    return this.groupFields(group).some((field: CourtField): boolean => !field.required &&
      rows.some((row: number): boolean => showsCourtField(field, row, this.inputs, this.fields, true) &&
        !showsCourtField(field, row, this.inputs, this.fields, false)));
  }

  private toggleOptionalFields(path: string): void {
    this.expandedGroups = this.expandedGroups.includes(path)
      ? this.expandedGroups.filter((item: string): boolean => item !== path)
      : this.expandedGroups.concat(path);
  }

  private issueLabel(path: string): string {
    const wildcard = path.replace(/\.[0-9]+\./, '.*.');
    const field = this.fields.find((item: CourtField) => item.path === wildcard);
    const group = this.issueGroup(path);
    const row = /\.([0-9]+)\./.exec(path);
    if (field !== undefined && row !== null && group !== undefined) {
      return group.label + ' ' + (Number(row[1]) + 1).toString() + ' · ' + field.label;
    }
    return field?.label ?? group?.label ?? '表单内容';
  }

  private issueGroup(path: string): CourtGroup | undefined {
    return GROUPS.slice().reverse().find((item: CourtGroup) => path === item.path ||
      path.startsWith(item.path + '.'));
  }

  private openIssue(path: string): void {
    this.issueTarget = path;
    const group = this.issueGroup(path);
    if (this.compact) {
      this.currentSection = compactSection(path);
      const detail = compactDetail(path);
      if (detail !== '') this.expand(detail);
      if (group !== undefined && ['jurisdiction', 'preservation', 'mediation'].includes(group.path)) this.expand(group.path);
      if (group !== undefined && ['parties', 'parties.agents', 'parties.thirdParty'].includes(group.path)) {
        this.expand('otherParties');
      }
      if (path === LOAN_AMOUNTS[1] || path === LOAN_AMOUNTS[2]) this.sharedLoan = false;
      if (path.startsWith('claims.total')) this.expand('total');
    }
    if (group === undefined) return;
    this.activeGroup = group.path;
    const wildcard = path.replace(/\.[0-9]+\./, '.*.');
    if (this.fields.find((field: CourtField) => field.path === wildcard)?.required === false &&
      !this.expandedGroups.includes(group.path)) {
      this.expandedGroups = this.expandedGroups.concat(group.path);
    }
    this.onStageChanged();
    clearTimeout(this.locateTimer);
    this.locateTimer = setTimeout(() => {
      if (this.visible && this.stage === 'form' && this.issueTarget === path) this.onLocateIssue(path);
    }, 80);
  }

  private expand(path: string): void {
    if (!this.expandedGroups.includes(path)) this.expandedGroups = this.expandedGroups.concat(path);
  }

  private hasInterestDetails(): boolean {
    return this.inputs.some((input: CourtInput) => input.path.startsWith('claims.interest.') &&
      input.path !== INTEREST_REQUESTED && input.value.trim() !== '');
  }

  private setLoanAmount(value: string): void {
    for (const path of LOAN_AMOUNTS) this.change(path, value);
  }

  private chooseSharedLoan(checked: boolean): void {
    if (checked && !canShareLoanAmount(this.inputs)) return;
    this.sharedLoan = checked;
    if (!checked) return;
    const path = LOAN_AMOUNTS.find((key: string): boolean => this.read(key) !== '');
    if (path !== undefined) this.setLoanAmount(this.read(path));
  }

  private reuseRoles(): void {
    for (const role of samePartyRoles(this.inputs)) this.change(role.path, role.value);
  }

  private acceptTotal(): void {
    const suggestion = compactTotalSuggestion(this.inputs);
    if (suggestion === '') return;
    this.change('claims.totalAmount', suggestion);
    if (this.read('claims.totalCurrency').trim() === '') this.change('claims.totalCurrency', '人民币');
    this.expandedGroups = this.expandedGroups.filter((path: string): boolean => path !== 'total');
  }

  private firstSectionIssue(section: string): string {
    return this.problems.find((path: string) => compactSection(path) === section) ?? '';
  }

  private sectionIssues(section: string): number {
    return this.problems.filter((path: string) => compactSection(path) === section).length;
  }

  private selectSection(section: string): void {
    const first = this.firstSectionIssue(section);
    if (first !== '') {
      this.openIssue(first);
    } else {
      this.currentSection = section;
      this.issueTarget = '';
      this.onStageChanged();
    }
  }

  private detailFields(group: CourtGroup, detail: string): CourtField[] {
    return this.groupFields(group).filter((field: CourtField): boolean =>
      compactDetail(field.path) === detail && appliesToCourtField(field, 0, this.inputs, this.fields));
  }

  private detailSummary(group: CourtGroup, detail: string): string {
    const count = this.detailFields(group, detail).filter((field: CourtField) => this.read(field.path).trim() !== '').length;
    return count === 0 ? '' : ' · 已填 ' + count.toString() + ' 项';
  }

  private groupSummary(path: string): string {
    const count = this.inputs.filter((input: CourtInput) => input.path.startsWith(path + '.') &&
      input.value.trim() !== '' && !input.path.endsWith('.id') && !input.path.endsWith('.kind')).length;
    return count === 0 ? '' : ' · 已填 ' + count.toString() + ' 项';
  }

  private totalFields(): CourtField[] {
    return this.fields.filter((field: CourtField) => field.path.startsWith('claims.total'));
  }

  private copyCurrentDraft(): void {
    if (this.dirty || this.factText !== this.savedFactText || !this.canChangeFields()) return;
    this.getUIContext().showAlertDialog({
      title: '复制为精简版草稿？',
      message: '已保存的案情和字段会带入新草稿。新草稿需重新校验和确认。',
      primaryButton: { value: '取消', action: () => {} },
      secondaryButton: { value: '复制', action: () => { this.copyCompact(this.revision); } }
    });
  }

  private shownGroups(): CourtGroup[] {
    return GROUPS.filter((group: CourtGroup) => (this.activeGroup === '' || group.path === this.activeGroup) &&
      (group.path !== 'parties.agents' || this.read('parties.agentPresence') === '有'));
  }

  private addRow(path: string): void {
    const row = this.rows(path).length;
    if (row >= 25) return;
    const prefix = path + '.' + row.toString() + '.';
    if (path !== 'signatures' && path !== 'parties.agents') {
      this.change(prefix + 'id', util.generateRandomUUID(true));
      this.change(prefix + 'kind', 'natural');
    } else {
      this.change(prefix + (path === 'signatures' ? 'signatory' : 'name'), '');
    }
  }

  private deleteRow(path: string, row: number): void {
    if (this.previewBusy || this.generationTask !== '') return;
    const prefix = path + '.';
    const removedId = this.read(prefix + row.toString() + '.id');
    const result: CourtInput[] = [];
    for (const input of this.inputs) {
      if (!input.path.startsWith(prefix)) {
        if (removedId !== '' && input.path.endsWith('.principalRefs')) {
          result.push({ path: input.path,
            value: input.value.split('\n').filter((id: string) => id !== removedId).join('\n') });
        } else {
          result.push(input);
        }
        continue;
      }
      const remaining = input.path.slice(prefix.length);
      const dot = remaining.indexOf('.');
      const index = Number(remaining.slice(0, dot));
      if (index === row) continue;
      result.push({ path: prefix + (index > row ? index - 1 : index).toString() + remaining.slice(dot),
        value: input.value });
    }
    this.inputs = result;
    this.dirty = true;
  }

  private principalOptions(): PrincipalChoice[] {
    const options: PrincipalChoice[] = [];
    for (const group of GROUPS.slice(1, 4)) {
      for (const row of this.rows(group.path)) {
        const prefix = group.path + '.' + row.toString() + '.';
        options.push({ id: this.read(prefix + 'id'),
          text: group.label + ' ' + (row + 1).toString() + ' ' + this.read(prefix + 'name') });
      }
    }
    return options;
  }

  private async save(confirm: boolean): Promise<void> {
    await this.act(async () => {
      if (this.api === null) return;
      await this.saveDescription();
      if (this.dirty || this.snapshot === '') {
        const saved = await this.api.saveCourtFields(this.documentId, this.versionId, this.revision,
          encodeCourtFields(this.fields, this.inputs));
        this.revision = saved.revision;
        if (saved.status !== 'CONFIRMED') this.snapshot = '';
        this.dirty = false;
      }
      if (!confirm) {
        this.message = '草稿已保存';
        return;
      }
      if (!await this.checkForm(this.api)) return;
      if (this.snapshot === '') {
        const confirmed = await this.api.confirm(this.documentId, this.versionId, this.revision);
        this.snapshot = confirmed.snapshotId;
        this.revision = confirmed.revision ?? this.revision;
      }
      this.message = '表单已确认';
    });
  }

  private async checkForm(api: DocumentApi): Promise<boolean> {
    const validation = await api.validate(this.documentId, this.versionId, this.revision);
    this.problems = validation.issues.map((issue) => issue.code);
    if (this.problems.length > 0) {
      this.openIssue(this.problems[0]);
    } else {
      this.activeGroup = '';
      this.issueTarget = '';
    }
    return validation.valid;
  }

  @Builder
  editor(group: CourtGroup, field: CourtField, path: string) {
    Column({ space: 4 }) {
      Text((this.sharedLoan && path === LOAN_AMOUNTS[0] ? '约定、实付与交付金额' : field.label) +
        (field.required ? '（必填）' : '')).fontSize(14)
      if (this.problems.includes(path)) {
        Text(this.dateErrorPath === path ? this.message : '请核对该项').fontSize(13).fontColor('#A52E29')
      }
      if (field.type === 'CHOICE') {
        Select(field.options.map((option: string): SelectOption => ({
          value: option === 'natural' ? '自然人' : option === 'organization' ? '法人或非法人组织' : option
        })))
          .selected(field.options.indexOf(this.read(path)))
          .value(this.read(path) === 'natural' ? '自然人' : this.read(path) === 'organization' ? '法人或非法人组织' :
            (this.read(path) || (field.required ? '请选择' : '未填写')))
          .enabled(this.canChangeFields())
          .onSelect((index: number) => { this.changeField(group, field, path, field.options[index]); })
        if (this.compact && !field.required && this.read(path) !== '' && this.canChangeFields()) {
          Button('清空选择', { type: ButtonType.Normal }).height(40).backgroundColor(Color.Transparent)
            .fontColor(ACTION_COLOR).onClick(() => { this.changeField(group, field, path, ''); })
        }
      } else if (field.type === 'MULTIPLE') {
        ForEach(field.options, (option: string) => {
          Row({ space: 6 }) {
            Checkbox({ name: option, group: path })
              .select(this.read(path).split('\n').includes(option)).enabled(this.canChangeFields())
              .onChange((checked: boolean) => { this.toggle(group, field, path, option, checked); })
            Text(option).fontSize(13)
          }
        }, (option: string) => option)
      } else if (field.type === 'REFERENCES') {
        ForEach(this.principalOptions(), (option: PrincipalChoice) => {
          Row({ space: 6 }) {
            Checkbox({ name: option.id, group: path })
              .select(this.read(path).split('\n').includes(option.id)).enabled(this.canChangeFields())
              .onChange((checked: boolean) => { this.toggle(group, field, path, option.id, checked); })
            Text(option.text).fontSize(13)
          }
        }, (option: PrincipalChoice) => option.id)
      } else if (field.type === 'TEXT') {
        TextArea({ text: this.read(path), placeholder: field.label }).height(60).enabled(this.canChangeFields())
          .onChange((value: string) => { this.changeField(group, field, path, value); })
      } else {
        TextInput({ text: this.read(path), placeholder:
          field.type === 'PARTIAL_DATE' ? 'YYYY-MM 或 YYYY-MM-DD' :
            field.type === 'DATE' ? 'YYYY-MM-DD' : '请输入数值' }).enabled(this.canChangeFields())
          .onChange((value: string) => { this.changeField(group, field, path, value); })
      }
      if (this.canEdit && courtFieldReuse(path, this.inputs) !== undefined &&
        (path !== 'signatures.0.signatory' || this.rows('signatures').length === 1)) {
        Button(courtFieldReuse(path, this.inputs)?.label ?? '', { type: ButtonType.Normal })
          .height(44).backgroundColor(Color.Transparent).fontColor(ACTION_COLOR)
          .enabled(this.canChangeFields()).onClick(() => { this.reuseField(path); })
      }
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
    .id('d01-field-' + path)
  }

  @Builder
  groupPanel(group: CourtGroup) {
    Column({ space: 8 }) {
      Row({ space: 8 }) {
        Text(group.label).fontSize(17).fontWeight(FontWeight.Medium).layoutWeight(1)
        if (this.hasOptionalFields(group) || this.expandedGroups.includes(group.path)) {
          Button(this.expandedGroups.includes(group.path) ? '收起选填项' : '展开选填项', { type: ButtonType.Normal })
            .height(44).backgroundColor(Color.Transparent).fontColor(ACTION_COLOR)
            .accessibilityText(group.label + (this.expandedGroups.includes(group.path) ? '，收起选填项' : '，展开选填项'))
            .onClick(() => { this.toggleOptionalFields(group.path); })
        }
      }.width('100%')
      if (group.repeat) {
        ForEach(this.rows(group.path), (row: number) => {
          Column({ space: 5 }) {
            if (this.rows(group.path).length > group.defaultRows) {
              Row({ space: 8 }) {
                Text(group.label + ' ' + (row + 1).toString()).layoutWeight(1)
                Button('移除').enabled(this.canChangeFields()).onClick(() => { this.deleteRow(group.path, row); })
              }.width('100%')
            }
            ForEach(this.visibleFields(group, row),
              (field: CourtField) => {
              this.editor(group, field, courtFieldPath(field.path, row))
            }, (field: CourtField) => field.path)
          }.width('100%')
        }, (row: number) => row.toString())
        if (!this.compact || !['parties.plaintiff', 'parties.defendant'].includes(group.path) ||
          this.rows(group.path).length > 1 || this.expandedGroups.includes(group.path)) {
          Button('添加' + group.label).enabled(this.canChangeFields() && this.rows(group.path).length < 25)
            .onClick(() => { this.addRow(group.path); })
        }
      } else {
        ForEach(this.visibleFields(group, 0), (field: CourtField) => {
          this.editor(group, field, field.path)
        }, (field: CourtField) => field.path)
      }
    }
    .alignItems(HorizontalAlign.Start)
    .padding(12)
    .width('100%')
    .id('d01-field-' + group.path)
  }

  @Builder
  describePanel() {
    Column({ space: 12 }) {
      Text('描述案情').fontSize(18).fontWeight(FontWeight.Medium)
      Text('写下原告、被告、借款与还款经过，以及截至哪天还欠多少。').fontSize(14)
      TextArea({ text: this.factText, placeholder: '请输入虚构或已脱敏的案情' }).height(144)
        .enabled(!this.busy).onChange((value: string) => { this.editDescription(value); })
      if (this.factText !== '' || this.savedFactText !== '') {
        Text(this.savingDescription ? '正在保存案情…' : this.factText === this.savedFactText ? '案情已保存' : '案情尚未保存')
          .fontSize(13).fontColor(ACTION_COLOR)
      }
      Button(this.exampleOpen ? '收起示例' : '查看示例', { type: ButtonType.Normal })
        .height(44).backgroundColor(Color.Transparent).fontColor(ACTION_COLOR)
        .onClick(() => { this.exampleOpen = !this.exampleOpen; })
      if (this.exampleOpen) {
        Text('原告虚构甲向被告虚构乙出借款项。双方约定借款5万元，虚构甲于2026年6月1日转账交付5万元，' +
          '虚构乙已还本金2万元。截至2026年12月1日尚欠本金3万元。').fontSize(14)
      }
      Row({ space: 12 }) {
        Button(this.extractionTask !== '' && this.extractionRevision === this.revision ? '查询提取进度' : '提取并预填')
          .height(46).layoutWeight(1).backgroundColor(ACTION_COLOR)
          .enabled(!this.busy && this.factText.trim() !== '').onClick(() => { this.extract(false); })
        Button('直接填写', { type: ButtonType.Normal }).height(46).layoutWeight(1)
          .backgroundColor('#E4EBE4').fontColor(ACTION_COLOR)
          .enabled(!this.busy).onClick(() => { this.openForm(); })
      }.width('100%')
    }.width('100%').alignItems(HorizontalAlign.Start)
  }

  @Builder
  reviewPanel() {
    Column({ space: 12 }) {
      Text('核对提取结果').fontSize(18).fontWeight(FontWeight.Medium)
      Text('勾选要带入表单的内容。无对应栏位的摘录可复制或勾选追加到补充事实。').fontSize(14)
      if (!this.extractionComplete) {
        Text(this.coverageGaps.length > 0
          ? '案情查漏尚未完成。请核对以下原文段落，或重新提取。'
          : '案情已摘录，表单匹配尚未完成。可以先核对摘录或重新提取。').fontSize(14).fontColor(ACTION_COLOR)
        ForEach(this.coverageGaps, (gap: CourtCoverage) => {
          Text(this.savedFactText.slice(gap.startUtf16, gap.endUtf16).trim()).fontSize(14)
            .copyOption(CopyOptions.LocalDevice)
        }, (gap: CourtCoverage): string => gap.segmentId)
        Button('重新提取').height(44).enabled(!this.busy).onClick(() => {
          this.stage = 'describe';
          this.extract(false);
        })
      }
      if (this.fieldQuestions.length > 0) {
        Text('请补充以下信息').fontSize(14).fontColor(ACTION_COLOR)
        ForEach(this.fieldQuestions, (gap: CourtFieldGap) => {
          Text(gap.label + (gap.reason === 'REQUIRED_MISSING' ? '（必填）' : '（选填）')).fontSize(14)
        }, (gap: CourtFieldGap): string => gap.path)
      }
      ForEach(this.candidates, (item: CourtPrefill) => {
        Column({ space: 6 }) {
          Row({ space: 8 }) {
            if ((item.canApply && item.current.trim() === '') || item.canSupplement === true) {
              Checkbox({ name: item.path, group: 'courtPrefill' }).select(this.selected.includes(item.path))
                .accessibilityText((item.canSupplement === true ? '追加补充事实 ' : '采用 ') + item.label)
                .enabled(!this.busy)
                .onChange((checked: boolean) => { this.toggleCandidate(item.path, checked); })
            }
            Text(item.label).fontSize(16).fontWeight(FontWeight.Medium).layoutWeight(1)
          }.width('100%')
          if (item.canApply) {
            if (item.context !== '') Text('原文「' + item.context + '」').fontSize(13)
            Text((item.kind === 'DEFAULT' ? '待确认默认值 ' : item.kind === 'DERIVED' ? '推导值 ' : '提取值 ') +
              item.value).fontSize(15)
            if (item.asOf !== undefined) Text('计算截至 ' + item.asOf).fontSize(13)
          } else {
            Text(item.value).fontSize(15).copyOption(CopyOptions.LocalDevice)
            if (item.context !== '') Text('原文「' + item.context + '」').fontSize(13)
            if (item.canSupplement === true) Text('可追加到其他需要说明的内容').fontSize(13)
          }
          if (item.current.trim() !== '') Text('保留已填写内容 ' + item.current).fontSize(13).fontColor(ACTION_COLOR)
        }.width('100%').alignItems(HorizontalAlign.Start).padding(12).backgroundColor('#E9EEE9').borderRadius(8)
      }, (item: CourtPrefill): string => item.path)
      Button('采用并继续（' + this.selected.length.toString() + '项）').height(46).width('100%')
        .backgroundColor(ACTION_COLOR).enabled(!this.busy && this.selected.length > 0)
        .onClick(() => { this.adoptCandidates(); })
      Row({ space: 12 }) {
        Button('返回案情').enabled(!this.busy).onClick(() => { this.stage = 'describe'; })
        Button('直接填写').enabled(!this.busy).onClick(() => { this.openForm(); })
      }.width('100%')
    }.width('100%').alignItems(HorizontalAlign.Start)
  }

  @Builder
  compactNavigation() {
    Column({ space: 6 }) {
      ForEach([0, 2], (offset: number) => {
        Row({ space: 8 }) {
          ForEach(SECTIONS.slice(offset, offset + 2), (section: CourtSection) => {
            Button(section.label + (this.sectionIssues(section.id) === 0 ? '' :
              ' · ' + this.sectionIssues(section.id).toString() + '项'), { type: ButtonType.Normal })
              .layoutWeight(1).height(44).borderRadius(8)
              .backgroundColor(this.currentSection === section.id ? ACTION_COLOR : '#E4EBE4')
              .fontColor(this.currentSection === section.id ? Color.White : ACTION_COLOR)
              .onClick(() => { this.selectSection(section.id); })
          }, (section: CourtSection): string => section.id)
        }.width('100%')
      }, (offset: number): string => offset.toString())
    }.width('100%')
  }

  @Builder
  compactDisclosure(key: string, label: string) {
    Button((this.expandedGroups.includes(key) ? '收起' : '展开') + label, { type: ButtonType.Normal })
      .height(44).width('100%').borderRadius(8).backgroundColor('#E4EBE4').fontColor(ACTION_COLOR)
      .onClick(() => { this.toggleOptionalFields(key); })
  }

  @Builder
  compactDetails(group: CourtGroup, detail: CourtSection) {
    Column({ space: 8 }) {
      this.compactDisclosure(detail.id, detail.label + this.detailSummary(group, detail.id))
      if (this.expandedGroups.includes(detail.id)) {
        ForEach(this.detailFields(group, detail.id), (field: CourtField) => {
          this.editor(group, field, field.path)
        }, (field: CourtField): string => field.path)
      }
    }.width('100%').alignItems(HorizontalAlign.Start)
  }

  @Builder
  compactParties() {
    ForEach(GROUPS.filter((group: CourtGroup): boolean =>
      group.path === 'parties.plaintiff' || group.path === 'parties.defendant'), (group: CourtGroup) => {
      this.groupPanel(group)
    }, (group: CourtGroup): string => group.path)
    this.compactDisclosure('otherParties', '第三人与代理' + this.groupSummary('parties.thirdParty') +
      this.groupSummary('parties.agents'))
    if (this.expandedGroups.includes('otherParties')) {
      ForEach(GROUPS.filter((group: CourtGroup): boolean => group.path === 'parties.thirdParty' ||
        (group.path === 'parties.agents' && this.read('parties.agentPresence') === '有')), (group: CourtGroup) => {
        this.groupPanel(group)
      }, (group: CourtGroup): string => group.path)
      ForEach(this.fields.filter((field: CourtField) => field.path === 'parties.agentPresence'), (field: CourtField) => {
        this.editor(FACT_GROUP, field, field.path)
      }, (field: CourtField): string => field.path)
    }
  }

  @Builder
  compactFacts() {
    if (this.canEdit && samePartyRoles(this.inputs).length > 0) {
      Button('按原告出借、被告借款带入').height(44).enabled(this.canChangeFields())
        .backgroundColor(ACTION_COLOR).onClick(() => { this.reuseRoles(); })
    }
    Row({ space: 6 }) {
      Checkbox({ name: 'sharedLoan', group: 'compactFacts' }).select(this.sharedLoan)
        .accessibilityText('约定、实付和该次交付金额相同')
        .enabled(this.canChangeFields() && (this.sharedLoan || canShareLoanAmount(this.inputs)))
        .onChange((checked: boolean) => { this.chooseSharedLoan(checked); })
      Text('约定、实付和该次交付金额相同').fontSize(14).layoutWeight(1)
    }.width('100%')
    ForEach(this.detailFields(FACT_GROUP, '').filter((field: CourtField) => !this.sharedLoan ||
      (field.path !== LOAN_AMOUNTS[1] && field.path !== LOAN_AMOUNTS[2])), (field: CourtField) => {
      this.editor(FACT_GROUP, field, field.path)
    }, (field: CourtField): string => field.path)
    ForEach(FACT_DETAILS, (item: CourtSection) => {
      this.compactDetails(FACT_GROUP, item)
    }, (item: CourtSection): string => item.id)
  }

  @Builder
  compactClaims() {
    ForEach(this.detailFields(CLAIM_GROUP, '').filter((field: CourtField) =>
      !field.path.startsWith('claims.total') && field.path !== 'claims.principal.currencyNote'), (field: CourtField) => {
      this.editor(CLAIM_GROUP, field, field.path)
    }, (field: CourtField): string => field.path)
    if (this.read(INTEREST_REQUESTED) === '' && this.hasInterestDetails()) {
      Text('旧稿已带入利息明细。请选择是否主张利息后核对。').fontSize(14).fontColor(ACTION_COLOR)
    }
    if (this.read('claims.totalAmount') !== '' && this.read('claims.totalCurrency') !== '') {
      Text('标的总额 ' + this.read('claims.totalAmount') + ' · ' + this.read('claims.totalCurrency')).fontSize(15)
    }
    if (this.canEdit && compactTotalSuggestion(this.inputs) !== '' &&
      (this.read('claims.totalAmount') !== compactTotalSuggestion(this.inputs) ||
        this.read('claims.totalCurrency').trim() === '')) {
      Button('采用标的总额 ' + compactTotalSuggestion(this.inputs) + ' 元（人民币）')
        .height(44).backgroundColor(ACTION_COLOR).enabled(this.canChangeFields()).onClick(() => { this.acceptTotal(); })
    }
    this.compactDisclosure('total', '标的总额和币种')
    if (this.expandedGroups.includes('total')) {
      ForEach(this.fields.filter((field: CourtField) => field.path.startsWith('claims.total') ||
        field.path === 'claims.principal.currencyNote'), (field: CourtField) => {
        this.editor(CLAIM_GROUP, field, field.path)
      }, (field: CourtField): string => field.path)
    }
    this.compactDetails(CLAIM_GROUP, { id: 'otherClaims', label: '其他请求' })
    ForEach(GROUPS.filter((group: CourtGroup): boolean =>
      ['jurisdiction', 'preservation', 'mediation'].includes(group.path)), (group: CourtGroup) => {
      this.compactDisclosure(group.path, group.label + this.groupSummary(group.path))
      if (this.expandedGroups.includes(group.path)) {
        ForEach(this.detailFields(group, ''), (field: CourtField) => {
          this.editor(group, field, field.path)
        }, (field: CourtField): string => field.path)
      }
    }, (group: CourtGroup): string => group.path)
  }

  @Builder
  compactForm() {
    this.compactNavigation()
    if (this.issueTarget !== '' && this.problems.includes(this.issueTarget)) {
      Text('先核对：' + this.issueLabel(this.issueTarget)).fontSize(14).fontColor('#A52E29')
    }
    if (this.currentSection === 'parties') {
      this.compactParties()
    } else if (this.currentSection === 'facts') {
      this.compactFacts()
    } else if (this.currentSection === 'claims') {
      this.compactClaims()
    } else {
      ForEach(GROUPS.filter((group: CourtGroup) => group.path === 'signatures'), (group: CourtGroup) => {
        this.groupPanel(group)
      }, (group: CourtGroup): string => group.path)
    }
  }

  @Builder
  formPanel() {
    Column({ space: 10 }) {
      if (this.canDescribe()) {
        Button('从案情提取', { type: ButtonType.Normal }).height(44)
          .backgroundColor(Color.Transparent).fontColor(ACTION_COLOR)
          .enabled(!this.busy).onClick(() => { this.stage = 'describe'; })
      }
      if (this.compact) {
        this.compactForm()
      } else {
        if (this.compactAvailable && this.canEdit) {
          Button('复制为精简版').height(44)
            .enabled(this.canChangeFields() && !this.dirty && this.factText === this.savedFactText)
            .onClick(() => { this.copyCurrentDraft(); })
        }
        if (this.problems.length > 0) {
          ForEach(SECTIONS.filter((section: CourtSection) => this.sectionIssues(section.id) > 0),
            (section: CourtSection) => {
              Button(section.label + ' · ' + this.sectionIssues(section.id).toString() + '项待核对')
                .height(44).onClick(() => { this.selectSection(section.id); })
            }, (section: CourtSection): string => section.id)
          if (this.issueTarget !== '' && this.problems.includes(this.issueTarget)) {
            Text('先核对：' + this.issueLabel(this.issueTarget)).fontColor('#A52E29').fontSize(14)
          }
        }
        if (this.activeGroup !== '') {
          Button('查看全部栏目', { type: ButtonType.Normal }).height(44)
            .backgroundColor(Color.Transparent).fontColor(ACTION_COLOR).onClick(() => { this.activeGroup = ''; })
        }
        ForEach(this.shownGroups(), (group: CourtGroup) => {
          this.groupPanel(group)
        }, (group: CourtGroup) => group.path)
      }
      if (this.canEdit) {
        Row({ space: 8 }) {
          Button('保存草稿').enabled(this.canChangeFields()).onClick(() => { this.save(false); })
          Button('校验并确认').enabled(this.canChangeFields()).onClick(() => { this.save(true); })
        }
      }
      if (this.canGenerate && this.snapshot !== '' && !this.dirty) {
        GenerationPreviewEditor({ api: this.api, documentId: this.documentId, versionId: this.versionId,
          sourceRevision: this.revision, snapshotId: this.snapshot, activeTask: this.generationTask,
          canEdit: this.canEdit, courtForm: true,
          savedRevision: (revision: number) => { this.revision = revision; },
          activity: (busy: boolean, pending: boolean) => {
            this.previewBusy = busy || pending;
            if (!this.previewBusy) this.generationTask = '';
            this.reportDraftState();
          },
          submitted: this.submitted, unauthorized: this.onUnauthorized })
      }
    }.width('100%').alignItems(HorizontalAlign.Start)
  }

  build() {
    Column({ space: 10 }) {
      if (!this.compact) Text('民间借贷纠纷民事起诉状').fontSize(19).fontWeight(FontWeight.Bold)
      if (this.message !== '' && this.dateErrorPath === '') Text(this.message).fontSize(14)
      if (!this.ready) {
        Button('重新读取法院表单').enabled(!this.busy).onClick(() => { this.load(); })
      } else if (this.stage === 'describe') {
        this.describePanel()
      } else if (this.stage === 'review') {
        if (this.ledgerView !== null) {
          D01CourtLedgerPanel({ view: this.ledgerView, selected: this.selected, busy: this.busy, canEdit: this.canEdit,
            onToggle: (path: string, checked: boolean) => { this.toggleCandidate(path, checked); },
            onChoose: (key: string) => {
              if (this.ledgerView !== null) this.selected = selectCourtLedgerConflict(this.ledgerView, this.selected, key);
            },
            onFill: (path: string) => { this.openForm(); this.openIssue(path); },
            onApply: () => { this.adoptCandidates(); },
            onBack: () => { this.stage = 'describe'; },
            onManual: () => { this.openForm(); } })
        } else {
          this.reviewPanel()
        }
      } else {
        this.formPanel()
      }
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
  }
}
