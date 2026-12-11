import { util } from '@kit.ArkTS';
import { ApiFailure, DocumentApi } from '../../common/main/DocumentApi';
import type { DraftPreview, DraftSection, ReviewerChoice } from '../../common/main/DocumentApi';
import { errorLabel } from '../../common/main/D01Display';

const INK = '#18332A';
const MUTED = '#456258';
const ACTION = '#234C40';
const PALE = '#E6EEE8';

@Component
export struct GenerationPreviewEditor {
  api: DocumentApi | null = null;
  documentId: string = '';
  versionId: string = '';
  snapshotId: string = '';
  sourceRevision: number = 0;
  activeTask: string = '';
  canEdit: boolean = false;
  savedRevision: (revision: number) => void = () => {};
  activity: (busy: boolean, pending: boolean) => void = () => {};
  submitted: () => void = () => {};
  unauthorized: () => void = () => {};

  @State private sections: DraftSection[] = [];
  @State private reviewers: ReviewerChoice[] = [];
  @State private reviewer: string = '';
  @State private revision: number = 0;
  @State private busy: boolean = false;
  @State private pending: boolean = false;
  @State private unsaved: boolean = false;
  @State private notice: string = '';
  private taskId: string = '';
  private requestKey: string = '';

  aboutToAppear(): void {
    this.revision = this.sourceRevision;
    this.taskId = this.activeTask;
    if (this.taskId !== '') this.run(async (api: DocumentApi) => { await this.poll(api); });
  }

  private async run(action: (api: DocumentApi) => Promise<void>): Promise<void> {
    const api = this.api;
    if (this.busy || api === null) return;
    this.busy = true;
    this.activity(true, this.pending);
    this.notice = '';
    try {
      await action(api);
    } catch (error) {
      if (error instanceof ApiFailure) {
        if (error.status === 401) this.unauthorized();
        this.notice = errorLabel(error.status, error.code, '当前操作未完成。');
        if (error.status === 409 || error.status === 404) {
          this.pending = false;
          this.taskId = '';
          this.requestKey = '';
          this.notice = '版本已更新或已不可查看，请重新打开文书后核对。';
        }
      } else {
        this.notice = '暂时无法完成操作，已编辑的内容仍在当前页面。';
      }
    } finally {
      this.busy = false;
      this.activity(false, this.pending);
    }
  }

  private show(preview: DraftPreview, generated: boolean): void {
    if (preview.snapshotId !== this.snapshotId || preview.sourceRevision !== this.revision) {
      throw new ApiFailure(409, 'STALE_INPUT', 'Preview is stale');
    }
    this.sections = preview.sections;
    this.unsaved = generated;
  }

  private async poll(api: DocumentApi): Promise<void> {
    this.pending = true;
    const result = await api.getDraftPreviewTask(this.taskId);
    if (result.status === 'QUEUED' || result.status === 'RUNNING') {
      this.notice = '正文正在生成。';
      return;
    }
    this.pending = false;
    this.taskId = '';
    this.requestKey = '';
    if (result.status !== 'SUCCEEDED') {
      this.notice = 'AI 生成未完成，可重试或改用普通模板。';
      return;
    }
    if (result.kind === 'GENERATE') {
      this.submitted();
      return;
    }
    if (result.result === undefined) throw new Error('Missing draft preview');
    this.show(result.result, true);
    await this.loadReviewers(api);
  }

  private generate(): void {
    this.run(async (api: DocumentApi) => {
      if (this.requestKey === '') this.requestKey = util.generateRandomUUID(true);
      if (this.taskId === '') {
        this.taskId = await api.startDraftPreview(this.documentId, this.versionId, this.revision,
          this.snapshotId, this.requestKey);
      }
      await this.poll(api);
    });
  }

  private previewTemplate(): void {
    this.run(async (api: DocumentApi) => {
      this.show(await api.previewTemplate(this.documentId, this.versionId, this.revision, this.snapshotId), false);
      await this.loadReviewers(api);
    });
  }

  private edit(section: DraftSection, value: string): void {
    this.sections = this.sections.map((item: DraftSection): DraftSection => {
      return item.code === section.code
        ? { code: item.code, title: item.title, text: value, editable: item.editable } : item;
    });
    this.unsaved = true;
  }

  private save(): void {
    const section = this.sections.find((item: DraftSection): boolean => item.editable);
    if (section === undefined) return;
    this.run(async (api: DocumentApi) => {
      const result = await api.saveDraftSection(this.documentId, this.versionId, this.revision,
        this.snapshotId, section.code, section.text);
      this.revision = result.revision;
      this.savedRevision(result.revision);
      this.unsaved = false;
      this.notice = '正文已保存。';
    });
  }

  private async loadReviewers(api: DocumentApi): Promise<void> {
    const reviewers: ReviewerChoice[] = [];
    const visited = new Set<string>();
    let cursor = '';
    do {
      if (visited.has(cursor)) throw new Error('Reviewer list cannot advance');
      visited.add(cursor);
      const page = await api.listReviewers(this.documentId, cursor);
      reviewers.push(...page.reviewers);
      cursor = page.nextCursor ?? '';
    } while (cursor !== '');
    this.reviewers = reviewers;
    if (!reviewers.some((item: ReviewerChoice): boolean => item.reviewerId === this.reviewer)) this.reviewer = '';
  }

  private submit(): void {
    this.run(async (api: DocumentApi) => {
      await api.submitForReview(this.documentId, this.versionId, {
        expectedRevision: this.revision, snapshotId: this.snapshotId, reviewerId: this.reviewer
      });
      this.submitted();
    });
  }

  build() {
    Column({ space: 14 }) {
      Text('预览与送审').fontSize(20).fontColor(INK).fontWeight(FontWeight.Medium)
      Row({ space: 8 }) {
        Button('普通模板预览', { type: ButtonType.Normal }).layoutWeight(1).height(46).borderRadius(9)
          .backgroundColor(PALE).fontColor(ACTION).enabled(!this.busy && !this.pending && !this.unsaved)
          .onClick(() => { this.previewTemplate(); })
        Button(this.pending ? '刷新生成状态' : 'AI 生成预览', { type: ButtonType.Normal })
          .layoutWeight(1).height(46).borderRadius(9).backgroundColor(ACTION).fontColor(Color.White)
          .enabled(!this.busy && !this.unsaved)
          .onClick(() => { this.generate(); })
      }.width('100%')
      if (this.sections.some((section: DraftSection): boolean => section.editable)) {
        Text('预览使用已确认的表单。AI 只改写补充正文，保存后纳入送审。')
          .fontSize(13).lineHeight(20).fontColor(MUTED)
      }
      if (this.notice !== '') Text(this.notice).fontSize(14).lineHeight(21).fontColor(MUTED)
      ForEach(this.sections, (section: DraftSection) => {
        Column({ space: 8 }) {
          Text(section.title).fontSize(16).fontColor(ACTION).fontWeight(FontWeight.Medium)
          if (section.editable && this.canEdit) {
            TextArea({ text: section.text, placeholder: '填写补充正文' }).height(112)
              .enabled(!this.busy && !this.pending).onChange((text: string) => { this.edit(section, text); })
          } else if (section.text !== '') {
            Text(section.text).fontSize(15).lineHeight(24).fontColor(INK)
          }
        }.width('100%').alignItems(HorizontalAlign.Start).padding(12).borderRadius(8).backgroundColor('#F1F5F0')
      }, (section: DraftSection): string => section.code)
      if (this.sections.length > 0 && this.canEdit) {
        if (this.unsaved) {
          Row({ space: 8 }) {
            Button('保存正文').layoutWeight(1).height(44).backgroundColor(ACTION)
              .enabled(!this.busy && !this.pending).onClick(() => { this.save(); })
            Button('恢复已保存正文', { type: ButtonType.Normal }).layoutWeight(1).height(44).borderRadius(9)
              .backgroundColor(PALE).fontColor(ACTION).enabled(!this.busy && !this.pending)
              .onClick(() => { this.previewTemplate(); })
          }.width('100%')
        }
        Divider().color(PALE)
        Text('选择审核人').fontSize(16).fontColor(INK).fontWeight(FontWeight.Medium)
        if (this.reviewers.length === 0) {
          Text('暂无可选审核人，请核对文书授权。').fontSize(14)
        }
        ForEach(this.reviewers, (item: ReviewerChoice) => {
          Row({ space: 6 }) {
            Radio({ value: item.reviewerId, group: 'generation-preview-reviewers' })
              .checked(this.reviewer === item.reviewerId).enabled(!this.busy)
              .onChange((selected: boolean) => { if (selected) this.reviewer = item.reviewerId; })
            Text(item.displayName)
          }
        }, (item: ReviewerChoice): string => item.reviewerId)
        Row({ space: 8 }) {
          Button('刷新审核人', { type: ButtonType.Normal }).layoutWeight(1).height(44).borderRadius(9)
            .backgroundColor(PALE).fontColor(ACTION).enabled(!this.busy)
            .onClick(() => { this.run(async (api: DocumentApi) => { await this.loadReviewers(api); }); })
          Button('提交审核').layoutWeight(1).height(44).backgroundColor(ACTION)
            .enabled(!this.busy && !this.pending && !this.unsaved && this.reviewer !== '')
            .onClick(() => { this.submit(); })
        }.width('100%')
      }
    }.width('100%').alignItems(HorizontalAlign.Start).padding(16).borderRadius(10).backgroundColor(Color.White)
  }
}
