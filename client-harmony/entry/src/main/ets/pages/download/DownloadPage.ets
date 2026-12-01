import { ExportDownload, type ExportGateway, type ExportResponse,
  type FileSaver, type FileOpener, type ExportStage }
  from '../../common/main/ExportDownload';

// T09.2 / SPEC-09: download one specific approved version.
// Uses 陶's existing ExportDownload component directly — this page is only
// the thin UI shell that wires a documentId/versionId into ExportDownload.
// The public component covers contract validation (Content-Type, filename
// pattern D01-vN.docx, Content-Length), download/save/open stage progression,
// and per-stage failure reporting. See ExportDownload for the full contract.

export interface DownloadInput {
  documentId: string;
  versionId: string;
}

@Component
export struct DownloadPage {
  private gateway: ExportGateway = new FakeExportGateway();
  private fileStore: HarmonyFileSaver = new HarmonyFileSaver();
  private fileOpener: HarmonyFileOpener = new HarmonyFileOpener();

  @State private documentId: string = '';
  @State private versionId: string = '';
  @State private stage: ExportStage = 'idle';
  @State private filename: string = '';
  @State private byteLength: number = 0;
  @State private error: string = '';

  private downloader: ExportDownload | null = null;

  aboutToAppear(): void {
    this.rebuildDownloader();
  }

  private rebuildDownloader(): void {
    if (this.documentId !== '' && this.versionId !== '') {
      this.downloader = new ExportDownload(this.gateway, this.documentId, this.versionId);
    } else {
      this.downloader = null;
    }
  }

  private refreshView(): void {
    if (this.downloader === null) return;
    this.stage = this.downloader.stage;
    this.filename = this.downloader.filename;
    this.byteLength = this.downloader.byteLength;
    this.error = this.downloader.error;
  }

  private async doDownload(): Promise<void> {
    this.rebuildDownloader();
    if (this.downloader === null) {
      this.error = '请先输入文书 ID 和版本 ID';
      return;
    }
    this.error = '';
    await this.downloader.download();
    this.refreshView();
  }

  private async doSave(): Promise<void> {
    if (this.downloader === null) return;
    this.error = '';
    await this.downloader.save(this.fileStore);
    this.refreshView();
  }

  private async doOpen(): Promise<void> {
    if (this.downloader === null) return;
    this.error = '';
    await this.downloader.open(this.fileOpener);
    this.refreshView();
  }

  private stageText(s: ExportStage): string {
    switch (s) {
      case 'idle': return '未下载';
      case 'downloading': return '下载中';
      case 'downloaded': return '已下载';
      case 'saved': return '已保存';
      case 'opened': return '已打开';
      case 'failed': return '失败';
    }
  }

  private stageColor(s: ExportStage): ResourceColor {
    switch (s) {
      case 'downloading': return Color.Blue;
      case 'downloaded': return Color.Blue;
      case 'saved': return Color.Green;
      case 'opened': return Color.Green;
      case 'failed': return Color.Red;
      default: return Color.Gray;
    }
  }

  build() {
    Scroll() {
      Column({ space: 14 }) {
        Text('指定版本下载')
          .fontSize(22)
          .fontWeight(FontWeight.Bold)
        Text('使用陶的 ExportDownload 公共组件（SPEC-09 契约）')
          .fontSize(12)
          .fontColor(Color.Orange)

        Text('文书 ID').fontSize(13)
        TextInput({ placeholder: 'documentId', text: this.documentId })
          .onChange((v: string) => { this.documentId = v; this.rebuildDownloader(); })

        Text('版本 ID').fontSize(13)
        TextInput({ placeholder: 'versionId', text: this.versionId })
          .onChange((v: string) => { this.versionId = v; this.rebuildDownloader(); })

        Row({ space: 8 }) {
          Button('下载').onClick(() => this.doDownload())
          Button('保存').enabled(this.stage === 'downloaded').onClick(() => this.doSave())
          Button('打开').enabled(this.stage === 'saved').onClick(() => this.doOpen())
        }

        Row() {
          Text('当前状态：').fontSize(13)
          Text(this.stageText(this.stage))
            .fontSize(13)
            .fontColor(this.stageColor(this.stage))
        }

        if (this.filename !== '') {
          Text('文件名：' + this.filename).fontSize(13)
        }
        if (this.byteLength > 0) {
          Text('大小：' + this.byteLength.toString() + ' 字节').fontSize(13).fontColor(Color.Gray)
        }
        if (this.error !== '') {
          Text(this.error).fontSize(13).fontColor(Color.Red)
        }

        Text('阶段说明：idle → downloading → downloaded → saved → opened')
          .fontSize(11).fontColor(Color.Gray)
        Text('下载失败、文件名不符合 D01-vN.docx、Content-Type 不匹配等情况会停在 failed')
          .fontSize(11).fontColor(Color.Gray)
      }
      .alignItems(HorizontalAlign.Start)
      .width('100%')
      .padding(16)
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F4F5F7')
  }
}

// ---- Demo gateway + file saver/opener -----------------------------------------------------

// Demo-only fake gateway. Real adapter wraps 吕's DOCX export endpoint
// POST /documents/{documentId}/versions/{versionId}/exports.
class FakeExportGateway implements ExportGateway {
  async downloadExport(_documentId: string, _versionId: string): Promise<ExportResponse> {
    await new Promise(resolve => setTimeout(resolve, 300));
    // Build a minimal fake DOCX-ish byte sequence; real download is a DOCX binary.
    const text: string = 'PK fake-demo-docx-content';
    const bytes: Uint8Array = new Uint8Array(text.length);
    for (let i: number = 0; i < text.length; i++) {
      bytes[i] = text.charCodeAt(i);
    }
    const buf: ArrayBuffer = bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength);
    return {
      bytes: buf,
      contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
      contentDisposition: 'attachment; filename="D01-v1.docx"',
      contentLength: buf.byteLength
    };
  }
}

// Demo-only file saver: logs the save request. Real implementation wraps
// Harmony's file picker / document provider.
class HarmonyFileSaver implements FileSaver {
  async save(filename: string, bytes: ArrayBuffer): Promise<void> {
    console.info('[DemoSave] filename=' + filename + ' bytes=' + bytes.byteLength.toString());
  }
}

// Demo-only file opener: logs the open request. Real implementation wraps
// Harmony's generic file open intent.
class HarmonyFileOpener implements FileOpener {
  async open(filename: string): Promise<void> {
    console.info('[DemoOpen] filename=' + filename);
  }
}
