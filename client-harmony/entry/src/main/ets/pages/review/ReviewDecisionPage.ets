import type { ReviewDecisionGateway } from './ReviewContracts';
import type { ReviewDecision } from './ReviewContracts';

// T09.2 / SPEC-07: approve or reject one assigned review task.
// The page posts a decision with expectedRevision; the server re-checks
// permissions, assignment and version revision inside its own transaction
// (徐's JdbcReviewService.decide()). REJECTED requires non-blank opinion.

export class FakeReviewDecisionGateway implements ReviewDecisionGateway {
  async decide(
    reviewTaskId: string,
    expectedRevision: number,
    decision: ReviewDecision,
    opinion?: string
  ): Promise<{
    reviewTaskId: string;
    versionId: string;
    newRevision: number;
    status: ReviewDecision;
  }> {
    await new Promise(resolve => setTimeout(resolve, 300));

    if (decision === 'REJECTED' && (!opinion || opinion.trim() === '')) {
      throw new Error('REJECTION_REASON_REQUIRED: 退回必须填写意见');
    }
    if (expectedRevision < 0) {
      throw new Error('REVISION_CONFLICT: 修订号无效');
    }
    // Simulate a successful decision. Real API will validate revision ownership.
    return {
      reviewTaskId: reviewTaskId,
      versionId: 'ver-demo-' + reviewTaskId,
      newRevision: expectedRevision + 1,
      status: decision
    };
  }
}

@Component
export struct ReviewDecisionPage {
  private gateway: ReviewDecisionGateway = new FakeReviewDecisionGateway();
  @State private reviewTaskId: string = '';
  @State private expectedRevision: number = 0;
  @State private decision: ReviewDecision = 'APPROVED';
  @State private opinion: string = '';
  @State private submitting: boolean = false;
  @State private lastResult: string = '';
  @State private pageError: string = '';

  build() {
    Scroll() {
      Column({ space: 14 }) {
        Text('审核决定')
          .fontSize(22)
          .fontWeight(FontWeight.Bold)
        Text('演示组件，真实 API 由徐对接后替换 Gateway')
          .fontSize(12)
          .fontColor(Color.Orange)

        Text('任务 ID').fontSize(13)
        TextInput({ placeholder: 'reviewTaskId', text: this.reviewTaskId })
          .onChange((v: string) => this.reviewTaskId = v)

        Text('修订号').fontSize(13)
        TextInput({ placeholder: 'expectedRevision', text: this.expectedRevision.toString() })
          .onChange((v: string) => {
            const n: number = parseInt(v, 10);
            this.expectedRevision = isNaN(n) ? 0 : n;
          })

        Text('决定').fontSize(13)
        Row({ space: 8 }) {
          Button('通过')
            .enabled(this.decision !== 'APPROVED')
            .onClick(() => {
              this.decision = 'APPROVED';
            })
          Button('退回')
            .enabled(this.decision !== 'REJECTED')
            .onClick(() => {
              this.decision = 'REJECTED';
            })
        }

        if (this.decision === 'REJECTED') {
          Text('退回意见（必填）').fontSize(13).fontColor(Color.Red)
          TextArea({ placeholder: '请说明退回理由…', text: this.opinion })
            .height(120)
            .onChange((v: string) => this.opinion = v)
        }

        Button('提交决定')
          .width('100%')
          .enabled(!this.submitting && this.reviewTaskId !== '')
          .onClick(() => {
            this.submit();
          })

        if (this.submitting) {
          Text('提交中…').fontSize(13).fontColor(Color.Gray)
        }
        if (this.lastResult !== '') {
          Text(this.lastResult).fontSize(13).fontColor(Color.Green)
        }
        if (this.pageError !== '') {
          Text(this.pageError).fontSize(13).fontColor(Color.Red)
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

  private async submit(): Promise<void> {
    this.submitting = true;
    this.pageError = '';
    this.lastResult = '';
    try {
      const result = await this.gateway.decide(
        this.reviewTaskId, this.expectedRevision, this.decision, this.opinion);
      this.lastResult = (this.decision === 'APPROVED' ? '通过' : '退回')
        + '成功；新版本修订号：' + result.newRevision.toString();
    } catch (e) {
      if (e instanceof Error) {
        this.pageError = e.message;
      } else {
        this.pageError = '提交失败';
      }
    } finally {
      this.submitting = false;
    }
  }
}
