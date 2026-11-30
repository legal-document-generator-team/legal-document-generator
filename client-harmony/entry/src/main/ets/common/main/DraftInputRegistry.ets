// Keeps unsaved D01 edits in memory per account and version while the app process
// lives (SPEC-02). Entries are dropped after a confirmed save or on logout.

export class DraftInputRegistry {
  private accounts: Map<string, Map<string, string>> = new Map<string, Map<string, string>>();

  remember(accountId: string, versionId: string, text: string): void {
    let versions: Map<string, string> | undefined = this.accounts.get(accountId);
    if (versions === undefined) {
      versions = new Map<string, string>();
      this.accounts.set(accountId, versions);
    }
    versions.set(versionId, text);
  }

  recall(accountId: string, versionId: string): string | undefined {
    const versions: Map<string, string> | undefined = this.accounts.get(accountId);
    if (versions === undefined) {
      return undefined;
    }
    return versions.get(versionId);
  }

  forget(accountId: string, versionId: string): void {
    const versions: Map<string, string> | undefined = this.accounts.get(accountId);
    if (versions === undefined) {
      return;
    }
    versions.delete(versionId);
    if (versions.size === 0) {
      this.accounts.delete(accountId);
    }
  }

  clearAccount(accountId: string): void {
    this.accounts.delete(accountId);
  }

  size(): number {
    let total: number = 0;
    this.accounts.forEach((versions: Map<string, string>) => {
      total += versions.size;
    });
    return total;
  }
}
