import { util } from '@kit.ArkTS';
import { ApiFailure, DocumentApi } from '../../common/main/DocumentApi';
import type { CourtField, CourtInput, ReviewerChoice } from '../../common/main/DocumentApi';
import { appliesToCourtField, courtFieldPath, encodeCourtFields } from '../../common/main/CourtFormDraft';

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
  @State private revision: number = 0;
  @State private snapshot: string = '';
  @State private dirty: boolean = false;
  @State private reviewers: ReviewerChoice[] = [];
  @State private reviewer: string = '';
  @State private generationTask: string = '';
  @State private generationStatus: string = '';
  private generationKey: string = '';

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
      if (this.generationTask !== '') {
        await this.readGenerationStatus();
      } else if (this.snapshot !== '' && this.canGenerate) {
        await this.loadReviewers();
      }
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

  private async loadReviewers(): Promise<void> {
    if (this.api === null) return;
    let cursor = '';
    const result: ReviewerChoice[] = [];
    do {
      const page = await this.api.listReviewers(this.documentId, cursor);
      for (const reviewer of page.reviewers) result.push(reviewer);
      if (page.nextCursor !== null && page.nextCursor === cursor) throw new Error('审核人列表无法继续读取');
      cursor = page.nextCursor ?? '';
    } while (cursor !== '');
    this.reviewers = result;
  }

  private read(path: string): string {
    return this.inputs.find((input: CourtInput) => input.path === path)?.value ?? '';
  }

  private change(path: string, value: string): void {
    if (this.generationTask !== '') return;
    this.inputs = this.inputs.filter((input: CourtInput) => input.path !== path).concat([{ path, value }]);
    this.dirty = true;
    this.problems = [];
    this.generationKey = '';
    this.generationTask = '';
    this.generationStatus = '';
  }

  private toggle(path: string, option: string, checked: boolean): void {
    const retained = this.read(path).split('\n').filter((value: string) => value !== '' && value !== option);
    if (checked) retained.push(option);
    this.change(path, retained.join('\n'));
  }

  private rows(path: string): number[] {
    const rows = new Set<number>();
    for (const value of this.inputs) {
      if (value.path.startsWith(path + '.')) {
        const index = value.path.slice(path.length + 1).split('.')[0];
        if (/^[0-9]+$/.test(index)) rows.add(Number(index));
      }
    }
    return Array.from(rows).sort((a: number, b: number) => a - b);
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
    if (this.generationTask !== '') return;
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
      if (this.canGenerate) await this.loadReviewers();
      this.message = '表单已确认';
    });
  }

  private async submit(generate: boolean): Promise<void> {
    await this.act(async () => {
      if (this.api === null) return;
      if (!generate) {
        await this.api.submitForReview(this.documentId, this.versionId, {
          expectedRevision: this.revision, snapshotId: this.snapshot, reviewerId: this.reviewer
        });
        this.submitted();
        return;
      }
      if (this.generationTask === '') {
        if (this.generationKey === '') this.generationKey = util.generateRandomUUID(true);
        const created = await this.api.createGenerationTask(this.documentId, this.versionId, {
          expectedRevision: this.revision, snapshotId: this.snapshot, reviewerId: this.reviewer
        }, this.generationKey);
        this.generationTask = created.taskId;
      }
      await this.readGenerationStatus();
    });
  }

  private async readGenerationStatus(): Promise<void> {
    if (this.api === null || this.generationTask === '') return;
    const task = await this.api.getTaskStatus(this.generationTask);
    this.generationStatus = task.status;
    if (task.status === 'SUCCEEDED') {
      this.submitted();
    } else if (task.status === 'FAILED' || task.status === 'TIMED_OUT') {
      this.message = task.failureCode ?? '生成未完成，可以改为人工送审';
      this.generationTask = '';
      this.generationKey = '';
      if (this.canGenerate && this.snapshot !== '') await this.loadReviewers();
    }
  }

  @Builder
  editor(field: CourtField, path: string) {
    Column({ space: 4 }) {
      Text(field.label + (field.required ? '（必填）' : '')).fontSize(14)
      if (field.type === 'CHOICE') {
        Select(field.options.map((option: string): SelectOption => ({
          value: option === 'natural' ? '自然人' : option === 'organization' ? '法人或非法人组织' : option
        })))
          .selected(field.options.indexOf(this.read(path)))
          .value(this.read(path) === 'natural' ? '自然人' : this.read(path) === 'organization' ? '法人或非法人组织' :
            (this.read(path) || '请选择'))
          .enabled(!this.busy)
          .onSelect((index: number) => { this.change(path, field.options[index]); })
      } else if (field.type === 'MULTIPLE') {
        ForEach(field.options, (option: string) => {
          Row({ space: 6 }) {
            Checkbox({ name: option, group: path })
              .select(this.read(path).split('\n').includes(option)).enabled(!this.busy)
              .onChange((checked: boolean) => { this.toggle(path, option, checked); })
            Text(option).fontSize(13)
          }
        }, (option: string) => option)
      } else if (field.type === 'REFERENCES') {
        ForEach(this.principalOptions(), (option: PrincipalChoice) => {
          Row({ space: 6 }) {
            Checkbox({ name: option.id, group: path })
              .select(this.read(path).split('\n').includes(option.id)).enabled(!this.busy)
              .onChange((checked: boolean) => { this.toggle(path, option.id, checked); })
            Text(option.text).fontSize(13)
          }
        }, (option: PrincipalChoice) => option.id)
      } else if (field.type === 'TEXT') {
        TextArea({ text: this.read(path), placeholder: field.label }).height(60).enabled(!this.busy)
          .onChange((value: string) => { this.change(path, value); })
      } else {
        TextInput({ text: this.read(path), placeholder:
          field.type === 'PARTIAL_DATE' ? 'YYYY-MM 或 YYYY-MM-DD' :
            field.type === 'DATE' ? 'YYYY-MM-DD' : '请输入数值' }).enabled(!this.busy)
          .onChange((value: string) => { this.change(path, value); })
      }
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
  }

  @Builder
  groupPanel(group: CourtGroup) {
    Column({ space: 8 }) {
      Text(group.label).fontSize(17).fontWeight(FontWeight.Medium)
      if (group.repeat) {
        ForEach(this.rows(group.path), (row: number) => {
          Column({ space: 5 }) {
            Row({ space: 8 }) {
              Text(group.label + ' ' + (row + 1).toString()).layoutWeight(1)
              if (this.rows(group.path).length > group.defaultRows) {
                Button('移除').enabled(!this.busy).onClick(() => { this.deleteRow(group.path, row); })
              }
            }.width('100%')
            ForEach(this.fields.filter((field: CourtField) => field.path.startsWith(group.path + '.*.') &&
              !field.path.endsWith('.id') && appliesToCourtField(field, row, this.inputs, this.fields)),
              (field: CourtField) => {
              this.editor(field, courtFieldPath(field.path, row))
            }, (field: CourtField) => field.path)
          }.width('100%')
        }, (row: number) => row.toString())
        Button('添加' + group.label).enabled(!this.busy && this.rows(group.path).length < 25)
          .onClick(() => { this.addRow(group.path); })
      } else {
        ForEach(this.fields.filter((field: CourtField) => field.path.startsWith(group.path + '.') &&
          !field.path.includes('.*.') && appliesToCourtField(field, 0, this.inputs, this.fields)), (field: CourtField) => {
          this.editor(field, field.path)
        }, (field: CourtField) => field.path)
      }
    }
    .alignItems(HorizontalAlign.Start)
    .padding(12)
    .width('100%')
    .enabled(this.canEdit && this.generationTask === '')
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
        ForEach(GROUPS.filter((group: CourtGroup) => group.path !== 'parties.agents' ||
          this.read('parties.agentPresence') === '有'), (group: CourtGroup) => {
          this.groupPanel(group)
        }, (group: CourtGroup) => group.path)
        if (this.canEdit) {
          Row({ space: 8 }) {
            Button('保存草稿').enabled(!this.busy && this.generationTask === '').onClick(() => { this.save(false); })
            Button('校验并确认').enabled(!this.busy && this.generationTask === '').onClick(() => { this.save(true); })
          }
        }
        if (this.problems.length > 0) Text('请核对 ' + this.problems.join('、')).fontColor(Color.Red)
        if (this.generationTask !== '') {
          Button('刷新生成状态').enabled(!this.busy)
            .onClick(() => { this.act(async () => { await this.readGenerationStatus(); }); })
        } else if (this.canGenerate && this.snapshot !== '' && !this.dirty) {
          Text('选择审核人').fontWeight(FontWeight.Medium)
          ForEach(this.reviewers, (item: ReviewerChoice) => {
            Row({ space: 6 }) {
              Radio({ value: item.reviewerId, group: 'd01-court-reviewers' })
                .checked(this.reviewer === item.reviewerId)
                .onChange((selected: boolean) => { if (selected) this.reviewer = item.reviewerId; })
              Text(item.displayName)
            }
          }, (item: ReviewerChoice) => item.reviewerId)
          Row({ space: 6 }) {
            if (this.canEdit) {
              Button('人工送审').enabled(!this.busy && this.reviewer !== '')
                .onClick(() => { this.submit(false); })
            }
            Button('生成并送审')
              .enabled(!this.busy && this.reviewer !== '').onClick(() => { this.submit(true); })
          }
        }
        if (this.generationStatus !== '') Text(this.generationStatus).fontSize(13)
      }
      if (this.message !== '') Text(this.message).fontSize(13)
    }
    .width('100%')
  }
}
