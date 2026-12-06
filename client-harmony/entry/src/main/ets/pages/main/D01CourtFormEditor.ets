import { util } from '@kit.ArkTS';
import { ApiFailure, DocumentApi } from '../../common/main/DocumentApi';
import type { CourtField, CourtInput } from '../../common/main/DocumentApi';
import type { CandidateElement } from '../../common/main/ElementReviewModel';
import { GenerationPreviewEditor } from './GenerationPreviewEditor';
import { courtFieldPath, courtFieldReuse, courtRows, encodeCourtFields, showsCourtField } from '../../common/main/CourtFormDraft';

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

const ACTION_COLOR: string = '#234C40';

@Component
export struct D01CourtFormEditor {
  api: DocumentApi | null = null;
  documentId: string = '';
  versionId: string = '';
  canEdit: boolean = false;
  canGenerate: boolean = false;
  submitted: () => void = () => {};
  onUnauthorized: () => void = () => {};

  @State private fields: CourtField[] = [];
  @State private inputs: CourtInput[] = [];
  @State private source: string = '';
  @State private sourceVersion: number = 0;
  @State private showSource: boolean = false;
  @State private busy: boolean = false;
  @State private ready: boolean = false;
  @State private message: string = '';
  @State private problems: string[] = [];
  @State private expandedGroups: string[] = [];
  @State private revision: number = 0;
  @State private snapshot: string = '';
  @State private dirty: boolean = false;
  @State private generationTask: string = '';
  @State private previewBusy: boolean = false;
  @State private factText: string = '';
  @State private extractionTask: string = '';
  @State private candidates: CandidateElement[] = [];
  private extractionKey: string = '';

  aboutToAppear(): void {
    this.load();
  }

  private async act(action: () => Promise<void>): Promise<void> {
    if (this.busy) return;
    this.busy = true;
    this.message = '';
    try {
      await action();
    } catch (error) {
      if (error instanceof ApiFailure && error.status === 401) this.onUnauthorized();
      this.message = error instanceof Error ? error.message : '当前操作失败';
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
      const form = await this.api.courtFormFields(this.documentId, this.versionId);
      this.fields = form.fields;
      this.inputs = form.inputs;
      this.revision = version.revision;
      this.snapshot = version.currentSnapshotId ?? '';
      for (const group of GROUPS) {
        if (group.repeat && group.defaultRows > 0 && this.rows(group.path).length === 0) this.addRow(group.path);
      }
      this.dirty = false;
      this.ready = this.fields.length > 0;
    });
  }

  private async loadSource(): Promise<void> {
    if (this.showSource) {
      this.showSource = false;
      this.source = '';
      return;
    }
    await this.act(async () => {
      if (this.api === null) return;
      const old = await this.api.courtFormSource(this.documentId, this.versionId);
      if (old === null) {
        this.message = '当前没有可查看的旧版核对资料';
        return;
      }
      this.sourceVersion = old.versionNo;
      this.source = old.body;
      this.showSource = true;
    });
  }

  private async extract(): Promise<void> {
    await this.act(async () => {
      const api = this.api;
      if (api === null) return;
      if (this.extractionTask === '') {
        if (this.extractionKey === '') {
          const saved = await api.patchDraft(this.documentId, this.versionId, { factText: this.factText }, this.revision);
          this.revision = saved.revision;
          this.snapshot = '';
          this.extractionKey = util.generateRandomUUID(true);
        }
        this.extractionTask = await api.createExtractionTask(
          this.documentId, this.versionId, this.revision, this.extractionKey);
      }
      try {
        const candidates = await api.getExtractionResult(this.extractionTask, this.revision);
        if (candidates === null) {
          this.message = '正在提取，请刷新提取结果。';
          return;
        }
        this.candidates = candidates.filter((item: CandidateElement): boolean => item.value.trim() !== '');
        this.message = this.candidates.length === 0 ? '没有可应用的提取结果，请继续手动填写。' : '请核对提取结果。';
      } catch (error) {
        if (error instanceof ApiFailure && error.status === 200) {
          this.message = '提取未完成，请重试或手动填写。';
        } else {
          if (error instanceof Error) throw error;
          throw new Error('暂时无法读取提取结果');
        }
      }
      this.extractionTask = '';
      this.extractionKey = '';
    });
  }

  private acceptCandidate(candidate: CandidateElement): void {
    if (this.read(candidate.code) === '') this.change(candidate.code, candidate.value);
    this.candidates = this.candidates.filter((item: CandidateElement): boolean => item.code !== candidate.code);
  }

  private read(path: string): string {
    return this.inputs.find((input: CourtInput) => input.path === path)?.value ?? '';
  }

  private change(path: string, value: string): void {
    if (this.previewBusy || this.generationTask !== '') return;
    this.inputs = this.inputs.filter((input: CourtInput) => input.path !== path).concat([{ path, value }]);
    this.dirty = true;
    this.problems = [];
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
      showsCourtField(field, row, this.inputs, this.fields, expanded));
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
      const validation = await this.api.validate(this.documentId, this.versionId, this.revision);
      this.problems = validation.issues.map((issue) => {
        const wildcard = issue.code.replace(/\.[0-9]+\./, '.*.');
        return this.fields.find((field: CourtField) => field.path === wildcard)?.label ?? issue.code;
      });
      if (!validation.valid) return;
      if (this.snapshot === '') {
        const confirmed = await this.api.confirm(this.documentId, this.versionId, this.revision);
        this.snapshot = confirmed.snapshotId;
        this.revision = confirmed.revision ?? this.revision;
      }
      this.message = '表单已确认';
    });
  }

  @Builder
  editor(group: CourtGroup, field: CourtField, path: string) {
    Column({ space: 4 }) {
      Text(field.label + (field.required ? '（必填）' : '')).fontSize(14)
      if (field.type === 'CHOICE') {
        Select(field.options.map((option: string): SelectOption => ({
          value: option === 'natural' ? '自然人' : option === 'organization' ? '法人或非法人组织' : option
        })))
          .selected(field.options.indexOf(this.read(path)))
          .value(this.read(path) === 'natural' ? '自然人' : this.read(path) === 'organization' ? '法人或非法人组织' :
            (this.read(path) || '请选择'))
          .enabled(this.canChangeFields())
          .onSelect((index: number) => { this.changeField(group, field, path, field.options[index]); })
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
      if (this.canEdit && courtFieldReuse(path, this.inputs) !== undefined) {
        Button(courtFieldReuse(path, this.inputs)?.label ?? '', { type: ButtonType.Normal })
          .height(44).backgroundColor(Color.Transparent).fontColor(ACTION_COLOR)
          .enabled(this.canChangeFields()).onClick(() => { this.reuseField(path); })
      }
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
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
            Row({ space: 8 }) {
              Text(group.label + ' ' + (row + 1).toString()).layoutWeight(1)
              if (this.rows(group.path).length > group.defaultRows) {
                Button('移除').enabled(this.canChangeFields()).onClick(() => { this.deleteRow(group.path, row); })
              }
            }.width('100%')
            ForEach(this.visibleFields(group, row),
              (field: CourtField) => {
              this.editor(group, field, courtFieldPath(field.path, row))
            }, (field: CourtField) => field.path)
          }.width('100%')
        }, (row: number) => row.toString())
        Button('添加' + group.label).enabled(this.canChangeFields() && this.rows(group.path).length < 25)
          .onClick(() => { this.addRow(group.path); })
      } else {
        ForEach(this.visibleFields(group, 0), (field: CourtField) => {
          this.editor(group, field, field.path)
        }, (field: CourtField) => field.path)
      }
    }
    .alignItems(HorizontalAlign.Start)
    .padding(12)
    .width('100%')
  }

  build() {
    Column({ space: 10 }) {
      Text('民间借贷纠纷民事起诉状').fontSize(19).fontWeight(FontWeight.Bold)
      if (!this.ready) {
        Button('重新读取法院表单').enabled(!this.busy).onClick(() => { this.load(); })
      } else {
        Button(this.showSource ? '收起旧版核对资料' : '查看旧版核对资料')
          .enabled(!this.busy).onClick(() => { this.loadSource(); })
        if (this.showSource) {
          Text('旧版第 ' + this.sourceVersion.toString() + ' 版').fontWeight(FontWeight.Medium)
          Text(this.source).fontSize(14)
        }
        if (this.canGenerate && this.canEdit && this.snapshot === '' && this.generationTask === '') {
          Text('从案件描述提取信息').fontSize(16).fontWeight(FontWeight.Medium)
          TextArea({ text: this.factText, placeholder: '输入用于联调的虚构或已脱敏案件描述' }).height(96)
            .enabled(!this.busy && this.extractionTask === '').onChange((value: string) => {
              this.factText = value;
              this.candidates = [];
              this.extractionKey = '';
            })
          Button(this.extractionTask === '' ? '提取案件信息' : '刷新提取结果')
            .enabled(!this.busy && this.factText.trim() !== '').onClick(() => { this.extract(); })
          ForEach(this.candidates, (candidate: CandidateElement) => {
            Column({ space: 5 }) {
              Text(this.fields.find((field: CourtField): boolean => field.path === candidate.code)?.label ?? '案件要素')
              Text(candidate.value)
              Button('采用此项').enabled(!this.busy && this.read(candidate.code) === '')
                .onClick(() => { this.acceptCandidate(candidate); })
            }.width('100%').alignItems(HorizontalAlign.Start)
          }, (candidate: CandidateElement): string => candidate.code)
        }
        ForEach(GROUPS.filter((group: CourtGroup) => group.path !== 'parties.agents' ||
          this.read('parties.agentPresence') === '有'), (group: CourtGroup) => {
          this.groupPanel(group)
        }, (group: CourtGroup) => group.path)
        if (this.canEdit) {
          Row({ space: 8 }) {
            Button('保存草稿').enabled(!this.busy && this.generationTask === '' && this.extractionTask === '' && !this.previewBusy).onClick(() => { this.save(false); })
            Button('校验并确认').enabled(!this.busy && this.generationTask === '' && this.extractionTask === '' && !this.previewBusy).onClick(() => { this.save(true); })
          }
        }
        if (this.problems.length > 0) Text('请核对 ' + this.problems.join('、')).fontColor(Color.Red)
        if (this.canGenerate && this.snapshot !== '' && !this.dirty) {
          GenerationPreviewEditor({ api: this.api, documentId: this.documentId, versionId: this.versionId,
            sourceRevision: this.revision, snapshotId: this.snapshot, activeTask: this.generationTask,
            canEdit: this.canEdit,
            savedRevision: (revision: number) => { this.revision = revision; },
            activity: (busy: boolean, pending: boolean) => {
              this.previewBusy = busy || pending;
              if (!this.previewBusy) this.generationTask = '';
            },
            submitted: this.submitted, unauthorized: this.onUnauthorized })
        }
      }
      if (this.message !== '') Text(this.message).fontSize(13)
    }
    .width('100%')
  }
}
