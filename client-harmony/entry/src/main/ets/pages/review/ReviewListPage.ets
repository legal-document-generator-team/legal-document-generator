import type { MyReviewTaskSummary, ReviewListGateway } from './ReviewContracts';
import type { ReviewDecision, ReviewTaskStatus } from './ReviewContracts';
import { FakeReviewListGateway } from './ReviewDemo';

// T09.2: reviewer's assigned-task inbox.
// Routing and real session wiring are handed off; this page only owns the list UI
// and the decision action entry. Gateway is injected so the page can be driven
// by either the upcoming real API (via 徐's review endpoints) or a demo backend.
@Component
export struct ReviewListPage {
  private gateway: ReviewListGateway = new FakeReviewListGateway('ready');
  private active: boolean = false;
  @State private status: string = 'idle';
  @State private message: string = '';
  @State private tasks: MyReviewTaskSummary[] = [];
  @State private nextCursor: string = '';
  @State private canLoadMore: boolean = false;
  @State private pageError: string = '';
  @State private scenario: string = 'ready';

  aboutToAppear(): void {
    this.active = true;
    this.refresh();
  }

  aboutToDisappear(): void {
    this.active = false;
  }

  private async perform(action: () => Promise<void>): Promise<void> {
    if (!this.active || this.status === 'loading') {
      return;
    }
    this.pageError = '';
    this.status = 'loading';
    this.message = '';
    try {
      const pending: Promise<void> = action();
      await pending;
    } catch (ignored) {
      if (this.active) {
        this.pageError = '获取审核任务失败，请检查登录状态或网络';
      }
    }
  }

  private async refresh(): Promise<void> {
    await this.perform(async () => {
      const result = await this.gateway.fetchMyTasks();
      this.tasks = result.tasks;
      this.nextCursor = result.nextCursor ?? '';
      this.canLoadMore = this.nextCursor !== '';
      this.status = 'ready';
      this.message = this.tasks.length === 0 ? '暂无待办审核任务' : '';
    });
  }

  private async loadMore(): Promise<void> {
    if (!this.canLoadMore || this.nextCursor === '') {
      return;
    }
    await this.perform(async () => {
      const result = await this.gateway.fetchMyTasks(this.nextCursor);
      this.tasks = this.tasks.concat(result.tasks);
      this.nextCursor = result.nextCursor ?? '';
      this.canLoadMore = this.nextCursor !== '';
    });
  }

  private changeScenario(value: string): void {
    this.gateway = new FakeReviewListGateway(value);
    this.scenario = value;
    this.tasks = [];
    this.nextCursor = '';
    this.canLoadMore = false;
    this.status = 'idle';
    this.message = '';
    this.pageError = '';
    this.refresh();
  }

  private statusColor(taskStatus: ReviewTaskStatus, decision?: ReviewDecision): ResourceColor {
    if (taskStatus === 'DECIDED') {
      return decision === 'APPROVED' ? Color.Green : Color.Red;
    }
    return Color.Orange;
  }

  build() {
    Scroll() {
      Column({ space: 14 }) {
        Text('我的审核待办')
          .fontSize(22)
          .fontWeight(FontWeight.Bold)
        Text('演示数据，真实 API 对接后替换 Gateway 实现')
          .fontSize(12)
          .fontColor(Color.Orange)
        this.demoScenarios()
        Button('刷新')
          .width('100%')
          .enabled(this.status !== 'loading')
          .onClick(() => {
            this.refresh();
          })
        if (this.status === 'loading') {
          Text('加载中…').fontSize(13).fontColor(Color.Gray)
        }
        if (this.pageError !== '') {
          Text(this.pageError).fontSize(13).fontColor(Color.Red)
        }
        if (this.message !== '') {
          Text(this.message).fontSize(13).fontColor(Color.Gray)
        }
        this.taskCards()
        if (this.canLoadMore) {
          Button('加载更多')
            .width('100%')
            .enabled(this.status !== 'loading')
            .onClick(() => {
              this.loadMore();
            })
        }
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
    Row({ space: 8 }) {
      Button('有任务').enabled(this.scenario !== 'ready').onClick(() => this.changeScenario('ready'))
      Button('无任务').enabled(this.scenario !== 'empty').onClick(() => this.changeScenario('empty'))
      Button('无权').enabled(this.scenario !== 'denied').onClick(() => this.changeScenario('denied'))
      Button('服务失败').enabled(this.scenario !== 'unavailable').onClick(() => this.changeScenario('unavailable'))
    }
  }

  @Builder
  taskCards() {
    Column({ space: 8 }) {
      ForEach(this.tasks, (task: MyReviewTaskSummary) => {
        Column({ space: 4 }) {
          Row() {
            Text('[' + task.documentType + '] 版本 ' + task.versionNo.toString())
              .fontSize(15)
              .fontWeight(FontWeight.Medium)
              .layoutWeight(1)
            Text(task.status === 'OPEN' ? '待审核' : (task.decision === 'APPROVED' ? '已通过' : '已退回'))
              .fontSize(12)
              .fontColor(this.statusColor(task.status, task.decision))
          }
          Text('任务：' + task.reviewTaskId).fontSize(12).fontColor(Color.Gray)
          Text('版本修订号：' + task.currentRevision.toString()).fontSize(12).fontColor(Color.Gray)
          if (task.decision === 'REJECTED' && task.opinion) {
            Text('退回意见：' + task.opinion).fontSize(12).fontColor(Color.Red)
          }
        }
        .alignItems(HorizontalAlign.Start)
        .width('100%')
        .padding(12)
        .backgroundColor(Color.White)
        .borderRadius(8)
      }, (task: MyReviewTaskSummary) => task.reviewTaskId)
    }
    .alignItems(HorizontalAlign.Start)
    .width('100%')
  }
}
