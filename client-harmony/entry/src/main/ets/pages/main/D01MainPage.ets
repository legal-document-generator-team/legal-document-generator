import { describeFlow, FlowSnapshot, FlowViewState } from '../../common/main/MainFlowViewState';

// D01 main flow page skeleton. The page renders the shared flow state model; real
// login, document loading and actions are enabled once the API origin and upstream
// session/version contracts are connected and verified on a device.
@Component
export struct D01MainPage {
  @State private session: string = 'anonymous';
  @State private draft: string = 'saved';
  @State private validation: string = 'unchecked';
  @State private generation: string = 'idle';

  private snapshot(): FlowSnapshot {
    return {
      session: this.session,
      draft: this.draft,
      validation: this.validation,
      generation: this.generation
    };
  }

  private viewState(): FlowViewState {
    return describeFlow(this.snapshot());
  }

  private toneColor(tone: string): ResourceColor {
    if (tone === 'error') {
      return Color.Red;
    }
    if (tone === 'warning') {
      return Color.Orange;
    }
    return Color.Green;
  }

  build() {
    Column({ space: 16 }) {
      Text('D01 民事起诉状')
        .fontSize(22)
        .fontWeight(FontWeight.Bold)
      Text(this.viewState().statusText)
        .fontSize(16)
        .fontColor(this.toneColor(this.viewState().tone))
      Text('当前为组件骨架：登录、加载文书与流程操作将在服务地址、会话及上游接口接入并经设备验证后启用。')
        .fontSize(13)
        .fontColor(Color.Gray)
        .textAlign(TextAlign.Start)
    }
    .justifyContent(FlexAlign.Center)
    .padding(24)
    .width('100%')
    .height('100%')
  }
}
