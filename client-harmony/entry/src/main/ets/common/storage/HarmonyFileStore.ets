// Platform file storage for downloaded DOCX exports.
// Files are written to the application sandbox and opened through the system handler.
// Real-device storage, permission and DOCX handler behaviour still need device verification.

import { fileIo, fileUri } from '@kit.CoreFileKit';
import { common } from '@kit.AbilityKit';
import type { FileOpener, FileSaver } from '../main/ExportDownload';

export class HarmonyFileStore implements FileSaver, FileOpener {
  private context: common.UIAbilityContext;
  private lastSavedPath: string = '';

  constructor(context: common.UIAbilityContext) {
    this.context = context;
  }

  async save(filename: string, bytes: ArrayBuffer): Promise<void> {
    const path: string = this.context.filesDir + '/' + filename;
    const file = fileIo.openSync(path, fileIo.OpenMode.CREATE | fileIo.OpenMode.READ_WRITE | fileIo.OpenMode.TRUNC);
    try {
      const written: number = fileIo.writeSync(file.fd, bytes);
      if (written !== bytes.byteLength) {
        throw new Error('文件写入不完整');
      }
    } finally {
      fileIo.closeSync(file);
    }
    this.lastSavedPath = path;
  }

  async open(filename: string): Promise<void> {
    const path: string = this.lastSavedPath === '' ? this.context.filesDir + '/' + filename : this.lastSavedPath;
    if (!fileIo.accessSync(path)) {
      throw new Error('保存的文件不存在');
    }
    await this.context.openLink(fileUri.getUriFromPath(path));
  }
}
