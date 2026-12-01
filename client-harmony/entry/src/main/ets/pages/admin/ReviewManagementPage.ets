import { ReviewManagementModel } from './ReviewManagementModel';
import type { OpenTaskSummary, ReviewerSummary } from './ReviewManagementModel';
import { DemoReviewManagementGateway, DEMO_DOCUMENT_ID } from './ReviewManagementDemo';

// T09.3 / D-23: read-only component. Routing and real API/session wiring are separate handoffs.
@Component
export struct ReviewManagementPage {
  private model: ReviewManagementModel = new ReviewManagementModel(new DemoReviewManagementGateway('ready'), true);
  private active: boolean = false;
  @State private documentInput: string = DEMO_DOCUMENT_ID;
  @State private status: string = 'idle';
  @State private message: string = '';
  @State private tasks: OpenTaskSummary[] = [];
  @State private reviewers: ReviewerSummary[] = [];
  @State private canLoadTasks: boolean = false;
  @State private canLoadReviewers: boolean = false;
  @State private isDemo: boolean = true;
  @State private scenario: string = 'ready';
  @State private pageError: string = '';

  aboutToAppear(): void {
    this.active = true;
    this.model.setDocument(this.documentInput);
    this.sync();
    this.refresh();
  }

  aboutToDisappear(): void {
    this.active = false;
    this.model.clear();
    this.sync();
  }

  private sync(): void {
    const view = this.model.view();
    this.status = view.status;
    this.message = view.message;
    this.tasks = view.tasks;
    this.reviewers = view.reviewers;
    this.canLoadTasks = view.canLoadTasks;
    this.canLoadReviewers = view.canLoadReviewers;
    this.isDemo = view.isDemo;
  }

  private async perform(action: () => Promise<void>): Promise<void> {
    if (!this.active || this.status === 'loading') {
      return;
    }
    this.pageError = '';
    try {
      const pending: Promise<void> = action();
      this.sync();
      await pending;
    } catch (ignored) {
      if (this.active) {
        this.pageError = '查询失败，请重试';
      }
    } finally {
      if (this.active) {
        this.sync();
      }
    }
  }

  private async refresh(): Promise<void> {
    await this.perform(async () => {
      await this.model.refresh();
    });
  }

  private async moreTasks(): Promise<void> {
    await this.perform(async () => {
      await this.model.loadMoreTasks();
    });
  }

  private async moreReviewers(): Promise<void> {
    await this.perform(async () => {
      await this.model.loadMoreReviewers();
    });
  }

  private changeDocument(value: string): void {
    this.documentInput = value;
    this.pageError = '';
    this.model.setDocument(value);
    this.sync();
  }

  private changeScenario(value: string): void {
    this.model.clear();
    this.model = new ReviewManagementModel(new DemoReviewManagementGateway(value), true);
    this.scenario = value;
    this.pageError = '';
    this.model.setDocument(this.documentInput);
    this.sync();
    this.refresh();
  }

  private statusColor(): ResourceColor {
    if (this.status === 'denied' || this.status === 'error' || this.status === 'invalid_document') {
      return Color.Red;
    }
    if (this.status === 'unauthenticated') {
      return Color.Orange;
    }
    return Color.Gray;
  }

  build() {
    Scroll() {
      Column({ space: 14 }) {
        Text('审核管理查询')
          .fontSize(22)
          .fontWeight(FontWeight.Bold)
        if (this.isDemo) {
          Text('演示数据，未连接真实服务')
            .fontSize(14)
            .fontColor(Color.Orange)
          this.demoScenarios()
        }
        Text('查看指定文书的开放待审任务及合格审核人。')
          .fontSize(13)
          .fontColor(Color.Gray)
        TextInput({ placeholder: '文书 ID', text: this.documentInput })
          .onChange((value: string) => {
            this.changeDocument(value);
          })
        Button('查询 / 刷新')
          .width('100%')
          .enabled(this.status !== 'loading' && this.status !== 'invalid_document')
          .onClick(() => {
            this.refresh();
          })
        if (this.status === 'loading') {
          Text('正在查询…').fontSize(13).fontColor(Color.Gray)
        }
        if (this.message !== '') {
          Text(this.message).fontSize(13).fontColor(this.statusColor())
        }
        if (this.pageError !== '') {
          Text(this.pageError).fontSize(13).fontColor(Color.Red)
        }
        this.taskList()
        this.reviewerList()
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
  demoScenarios() {
    Column({ space: 8 }) {
      Text('演示场景').fontSize(13).fontColor(Color.Gray)
      Row({ space: 8 }) {
        Button('有数据').enabled(this.scenario !== 'ready').onClick(() => {
          this.changeScenario('ready');
        })
        Button('无数据').enabled(this.scenario !== 'empty').onClick(() => {
          this.changeScenario('empty');
        })
        Button('无权访问').enabled(this.scenario !== 'denied').onClick(() => {
          this.changeScenario('denied');
        })
      }
      Row({ space: 8 }) {
        Button('服务失败').enabled(this.scenario !== 'unavailable').onClick(() => {
          this.changeScenario('unavailable');
        })
        Button('登录失效').enabled(this.scenario !== 'unauthenticated').onClick(() => {
          this.changeScenario('unauthenticated');
        })
      }
    }
    .alignItems(HorizontalAlign.Start)
    .width('100%')
  }

  @Builder
  taskList() {
    Column({ space: 8 }) {
      Text('开放待审任务').fontSize(17).fontWeight(FontWeight.Medium)
      ForEach(this.tasks, (task: OpenTaskSummary) => {
        Column({ space: 4 }) {
          Text('版本 ' + task.versionNo.toString()).fontSize(15).fontWeight(FontWeight.Medium)
          Text('任务 ID：' + task.reviewTaskId).fontSize(12)
          Text('当前审核人 ID：' + task.reviewerId).fontSize(12)
          Text('修订号：' + task.revision.toString()).fontSize(12).fontColor(Color.Gray)
        }
        .alignItems(HorizontalAlign.Start)
        .width('100%')
        .padding(12)
        .backgroundColor(Color.White)
        .borderRadius(8)
      }, (task: OpenTaskSummary) => task.reviewTaskId)
      if ((this.status === 'ready' || this.status === 'empty') && this.tasks.length === 0) {
        Text('暂无开放待审任务').fontSize(13).fontColor(Color.Gray)
      }
      if (this.canLoadTasks) {
        Button('更多待审任务').enabled(this.status !== 'loading').onClick(() => {
          this.moreTasks();
        })
      }
    }
    .alignItems(HorizontalAlign.Start)
    .width('100%')
  }

  @Builder
  reviewerList() {
    Column({ space: 8 }) {
      Text('合格审核人').fontSize(17).fontWeight(FontWeight.Medium)
      ForEach(this.reviewers, (reviewer: ReviewerSummary) => {
        Column({ space: 4 }) {
          Text(reviewer.displayName).fontSize(15).fontWeight(FontWeight.Medium)
          Text('审核人 ID：' + reviewer.reviewerId).fontSize(12)
        }
        .alignItems(HorizontalAlign.Start)
        .width('100%')
        .padding(12)
        .backgroundColor(Color.White)
        .borderRadius(8)
      }, (reviewer: ReviewerSummary) => reviewer.reviewerId)
      if ((this.status === 'ready' || this.status === 'empty') && this.reviewers.length === 0) {
        Text('暂无合格审核人').fontSize(13).fontColor(Color.Gray)
      }
      if (this.canLoadReviewers) {
        Button('更多审核人').enabled(this.status !== 'loading').onClick(() => {
          this.moreReviewers();
        })
      }
    }
    .alignItems(HorizontalAlign.Start)
    .width('100%')
  }
}
