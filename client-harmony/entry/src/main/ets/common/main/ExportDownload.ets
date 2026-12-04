// D01 DOCX export download (T16-D01 contract / SPEC-09).
// Only a complete DOCX with the fixed filename and an exact Content-Length is accepted;
// download, save and open are recorded as separate stages so a server success is never
// reported as a saved file.

export type ExportStage = 'idle' | 'downloading' | 'downloaded' | 'saved' | 'opened' | 'failed';

export interface ExportResponse {
  bytes: ArrayBuffer;
  contentType: string;
  contentDisposition: string;
  contentLength: number;
  requestId?: string;
}

export interface ExportGateway {
  downloadExport(documentId: string, versionId: string): Promise<ExportResponse>;
}

export interface FileSaver {
  save(filename: string, bytes: ArrayBuffer): Promise<void>;
}

export interface FileOpener {
  open(filename: string): Promise<void>;
}

export class ExportFailure extends Error {
  readonly code: string;

  constructor(code: string, message: string) {
    super(message);
    this.name = 'ExportFailure';
    this.code = code;
  }
}

export const DOCX_CONTENT_TYPE: string =
  'application/vnd.openxmlformats-officedocument.wordprocessingml.document';

const FILENAME_PATTERN = /^D(?:01|09|10)-v[1-9][0-9]*\.docx$/;

export function parseAttachmentFilename(contentDisposition: string): string {
  const match = /filename="([^"]+)"/.exec(contentDisposition);
  return match === null ? '' : match[1];
}

// A fixed type and positive version number are part of the frozen contract.
export function isValidExportFilename(filename: string): boolean {
  return FILENAME_PATTERN.test(filename);
}

export class ExportDownload {
  private gateway: ExportGateway;
  private documentId: string;
  private versionId: string;
  private stageValue: ExportStage = 'idle';
  private filenameValue: string = '';
  private requestIdValue: string = '';
  private byteLengthValue: number = 0;
  private errorValue: string = '';
  private bytesValue: ArrayBuffer | null = null;
  private cancelled: boolean = false;

  constructor(gateway: ExportGateway, documentId: string, versionId: string) {
    this.gateway = gateway;
    this.documentId = documentId;
    this.versionId = versionId;
  }

  get stage(): ExportStage {
    return this.stageValue;
  }

  get requestId(): string {
    return this.requestIdValue;
  }

  get filename(): string {
    return this.filenameValue;
  }

  get byteLength(): number {
    return this.byteLengthValue;
  }

  get error(): string {
    return this.errorValue;
  }

  // A user-initiated cancel must not later be overwritten by an in-flight response.
  cancel(): void {
    if (this.stageValue !== 'downloading' && this.stageValue !== 'downloaded') {
      return;
    }
    this.cancelled = true;
    this.stageValue = 'failed';
    this.errorValue = '下载已取消';
    this.bytesValue = null;
    this.filenameValue = '';
    this.requestIdValue = '';
    this.byteLengthValue = 0;
  }

  async download(): Promise<void> {
    this.cancelled = false;
    this.stageValue = 'downloading';
    try {
      const response: ExportResponse = await this.gateway.downloadExport(this.documentId, this.versionId);
      if (this.cancelled) {
        return;
      }
      this.accept(response);
      this.stageValue = 'downloaded';
    } catch (error) {
      if (this.cancelled) {
        return;
      }
      this.recordFailure(error);
    }
  }

  async save(saver: FileSaver): Promise<void> {
    if (this.stageValue !== 'downloaded' || this.bytesValue === null) {
      throw new ExportFailure('NOT_DOWNLOADED', '尚未取得完整 DOCX');
    }
    try {
      await saver.save(this.filenameValue, this.bytesValue);
      this.stageValue = 'saved';
      this.errorValue = '';
      this.bytesValue = null;
    } catch (error) {
      this.errorValue = error instanceof Error ? error.message : '保存失败';
    }
  }

  async open(opener: FileOpener): Promise<void> {
    if (this.stageValue !== 'saved') {
      throw new ExportFailure('NOT_SAVED', '文件尚未保存，不能打开');
    }
    try {
      await opener.open(this.filenameValue);
      this.stageValue = 'opened';
      this.errorValue = '';
    } catch (error) {
      this.errorValue = error instanceof Error ? error.message : '打开失败';
    }
  }

  private accept(response: ExportResponse): void {
    if (response.bytes.byteLength === 0) {
      throw new ExportFailure('EMPTY_BODY', '导出响应没有文件内容');
    }
    if (response.contentType !== DOCX_CONTENT_TYPE) {
      throw new ExportFailure('INVALID_CONTENT_TYPE', '导出响应不是 DOCX 文件');
    }
    const filename: string = parseAttachmentFilename(response.contentDisposition);
    if (!isValidExportFilename(filename)) {
      throw new ExportFailure('INVALID_FILENAME', '导出文件名不符合契约');
    }
    // The frozen contract requires an exact length; a missing or zero Content-Length
    // must not be treated as a valid file.
    if (response.contentLength <= 0) {
      throw new ExportFailure('MISSING_LENGTH', '导出响应缺少有效的 Content-Length');
    }
    if (response.contentLength !== response.bytes.byteLength) {
      throw new ExportFailure('INCOMPLETE_BODY', '文件字节数与 Content-Length 不一致');
    }
    this.bytesValue = response.bytes;
    this.filenameValue = filename;
    this.requestIdValue = response.requestId ?? '';
    this.byteLengthValue = response.bytes.byteLength;
    this.errorValue = '';
  }

  private recordFailure(error: Object): void {
    this.stageValue = 'failed';
    this.errorValue = error instanceof Error ? error.message : '导出失败';
    this.bytesValue = null;
  }
}
