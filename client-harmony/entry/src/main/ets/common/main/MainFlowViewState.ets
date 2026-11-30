// Maps D01 flow component states to the text and gates shown on the main flow page.
// Pure function: the page only renders the result, so it can be verified without a device.

export type StatusTone = 'normal' | 'warning' | 'error';

export interface FlowSnapshot {
  session: string;
  draft: string;
  validation: string;
  generation: string;
}

export interface FlowViewState {
  statusText: string;
  tone: StatusTone;
  canConfirm: boolean;
  canGenerate: boolean;
  canRetry: boolean;
}

function blocked(text: string, tone: StatusTone, canRetry: boolean): FlowViewState {
  return { statusText: text, tone: tone, canConfirm: false, canGenerate: false, canRetry: canRetry };
}

export function describeFlow(snapshot: FlowSnapshot): FlowViewState {
  const canRetry: boolean = snapshot.generation === 'failed' || snapshot.generation === 'timed_out';
  if (snapshot.session !== 'authenticated') {
    return blocked(snapshot.session === 'restoring' ? '正在恢复登录…' : '请先登录', 'warning', canRetry);
  }
  if (snapshot.draft === 'conflict') {
    return blocked('保存冲突，请合并后重试', 'error', canRetry);
  }
  if (snapshot.draft === 'error') {
    return blocked('保存失败，输入已保留', 'error', canRetry);
  }
  if (snapshot.draft === 'saving') {
    return blocked('保存中…', 'warning', canRetry);
  }
  if (snapshot.draft === 'dirty') {
    return blocked('有未保存的修改', 'warning', canRetry);
  }
  if (snapshot.validation === 'invalid') {
    return blocked('存在缺项或冲突，请处理后重新校验', 'error', canRetry);
  }
  if (snapshot.validation === 'error') {
    return blocked('校验失败，请重试', 'error', canRetry);
  }
  if (snapshot.validation === 'checking') {
    return blocked('校验中…', 'warning', canRetry);
  }
  if (snapshot.validation !== 'valid') {
    return blocked('请先完成要素校验', 'warning', canRetry);
  }
  if (snapshot.generation === 'submitting') {
    return blocked('正在提交生成任务…', 'warning', canRetry);
  }
  if (snapshot.generation === 'queued' || snapshot.generation === 'running') {
    return blocked('生成中…', 'warning', canRetry);
  }
  if (snapshot.generation === 'failed') {
    return blocked('生成失败，可重试', 'error', true);
  }
  if (snapshot.generation === 'timed_out') {
    return blocked('生成超时，可重试', 'error', true);
  }
  if (snapshot.generation === 'succeeded') {
    return blocked('生成完成，等待审核', 'normal', false);
  }
  return {
    statusText: '可以确认',
    tone: 'normal',
    canConfirm: true,
    canGenerate: true,
    canRetry: false
  };
}
