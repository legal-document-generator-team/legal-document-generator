import type {
  HistoryGateway, HistoryVersionSummary, DocumentVersionStatus
} from './HistoryContracts';
import { FakeHistoryGateway } from './HistoryContracts';

// T09.2: document version timeline. Each row shows status, review outcome
// and the link to its parent (derived-from) version. Routing belongs to 陶.
@Component
export struct HistoryPage {
  private gateway: HistoryGateway = new FakeHistoryGateway('ready');
  @State private documentId: string = 'doc-demo-001';
  @State private scenario: string = 'ready';
  @State private status: string = 'idle';
  @State private message: string = '';
  @State private versions: HistoryVersionSummary[] = [];
  @State private pageError: string = '';

  private statusText(s: DocumentVersionStatus): string {
    switch (s) {
      case 'DRAFT': return '草稿';
      case 'CONFIRMED': return '已确认';
      case 'PENDING_REVIEW': return '待审核';
      case 'APPROVED': return '已通过';
      case 'REJECTED': return '已退回';
    }
  }

  private statusColor(s: DocumentVersionStatus): ResourceColor {
    switch (s) {
      case 'APPROVED': return Color.Green;
      case 'REJECTED': return Color.Red;
      case 'PENDING_REVIEW': return Color.Orange;
      default: return Color.Gray;
    }
  }

  aboutToAppear(): void {
    this.refresh();
  }

  private async refresh(): Promise<void> {
    this.status = 'loading';
    this.pageError = '';
    this.message = '';
    try {
      this.versions = await this.gateway.fetchVersions(this.documentId);
      this.status = 'ready';
      if (this.versions.length === 0) {
        this.message = '暂无版本历史';
      }
    } catch (e) {
      this.status = 'error';
      this.versions = [];
      this.pageError = e instanceof Error ? e.message : '加载历史失败';
    }
  }

  private changeScenario(value: string): void {
    this.scenario = value;
    this.gateway = new FakeHistoryGateway(value);
    this.refresh();
  }

  build() {
    Scroll() {
      Column({ space: 14 }) {
        Text('版本历史追踪')
          .fontSize(22)
          .fontWeight(FontWeight.Bold)
        Text('演示组件，真实 API 对接后替换 Gateway 实现')
          .fontSize(12)
          .fontColor(Color.Orange)
        TextInput({ placeholder: '文书 ID', text: this.documentId })
          .onChange((v: string) => { this.documentId = v; })
        Row({ space: 8 }) {
          Button('刷新').onClick(() => this.refresh())
          Button('有数据').enabled(this.scenario !== 'ready').onClick(() => this.changeScenario('ready'))
          Button('空').enabled(this.scenario !== 'empty').onClick(() => this.changeScenario('empty'))
          Button('无权').enabled(this.scenario !== 'denied').onClick(() => this.changeScenario('denied'))
        }
        if (this.status === 'loading') {
          Text('加载中…').fontSize(13).fontColor(Color.Gray)
        }
        if (this.pageError !== '') {
          Text(this.pageError).fontSize(13).fontColor(Color.Red)
        }
        if (this.message !== '') {
          Text(this.message).fontSize(13).fontColor(Color.Gray)
        }
        this.versionCards()
      }
      .alignItems(HorizontalAlign.Start)
      .width('100%')
      .padding(16)
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F4F5F7')
  }

  @Builder
  versionCards() {
    Column({ space: 8 }) {
      ForEach(this.versions, (v: HistoryVersionSummary) => {
        Column({ space: 4 }) {
          Row() {
            Text('版本 ' + v.versionNo.toString())
              .fontSize(15).fontWeight(FontWeight.Medium)
              .layoutWeight(1)
            Text(this.statusText(v.status))
              .fontSize(12).fontColor(this.statusColor(v.status))
          }
          Text('修订号：' + v.revision.toString()).fontSize(12).fontColor(Color.Gray)
          if (v.parentVersionId) {
            Text('源自版本：' + v.parentVersionId).fontSize(12).fontColor(Color.Gray)
          }
          if (v.reviewTaskId) {
            Text('审核任务：' + v.reviewTaskId).fontSize(12).fontColor(Color.Gray)
          }
          if (v.decision === 'APPROVED' && v.reviewDecidedAt) {
            Text('审核通过于 ' + v.reviewDecidedAt).fontSize(12).fontColor(Color.Green)
          }
          if (v.decision === 'REJECTED' && v.opinion) {
            Text('退回：' + v.opinion).fontSize(12).fontColor(Color.Red)
          }
        }
        .alignItems(HorizontalAlign.Start)
        .width('100%')
        .padding(12)
        .backgroundColor(Color.White)
        .borderRadius(8)
      }, (v: HistoryVersionSummary) => v.versionId)
    }
    .alignItems(HorizontalAlign.Start)
    .width('100%')
  }
}
