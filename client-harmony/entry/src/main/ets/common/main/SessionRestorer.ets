// D01 session restoration and logout (SPEC-01).
// The platform secure-storage implementation lives in the app shell; this coordinator
// only relies on a storage interface so it can be verified without a device.

export interface SessionStorage {
  read(): Promise<string>;
  write(token: string): Promise<void>;
  clear(): Promise<void>;
}

export interface SessionGateway {
  getMe(): Promise<void>;
  logout(): Promise<void>;
}

export interface SessionContext {
  setToken(token: string): void;
  getToken(): string;
  clear(): void;
}

export type SessionState = 'unknown' | 'restoring' | 'authenticated' | 'anonymous';

export class SessionFailure extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = 'SessionFailure';
    this.status = status;
  }
}

export class SessionRestorer {
  private storage: SessionStorage;
  private gateway: SessionGateway;
  private context: SessionContext;
  private stateValue: SessionState = 'unknown';
  private checked: boolean = false;

  constructor(storage: SessionStorage, gateway: SessionGateway, context: SessionContext) {
    this.storage = storage;
    this.gateway = gateway;
    this.context = context;
  }

  get state(): SessionState {
    return this.stateValue;
  }

  async restore(): Promise<SessionState> {
    if (this.checked && this.stateValue === 'authenticated') {
      return this.stateValue;
    }
    let token: string;
    try {
      token = await this.storage.read();
    } catch (error) {
      // Secure storage is unavailable: keep the state unknown instead of
      // reporting a logged-out user, and leave any stored token untouched.
      this.stateValue = 'unknown';
      this.checked = true;
      return this.stateValue;
    }
    if (token === '') {
      this.stateValue = 'anonymous';
      this.checked = true;
      return this.stateValue;
    }
    this.context.setToken(token);
    this.stateValue = 'restoring';
    try {
      await this.gateway.getMe();
      this.stateValue = 'authenticated';
    } catch (error) {
      if (error instanceof SessionFailure && error.status === 401) {
        this.context.clear();
        await this.storage.clear();
        this.stateValue = 'anonymous';
      } else {
        // A transport failure must not discard a possibly valid token.
        this.stateValue = 'unknown';
      }
    }
    this.checked = true;
    return this.stateValue;
  }

  // Logout clears local state even when the server call times out; the revocation
  // result is then unknown and must be treated as such by the caller.
  async logout(): Promise<void> {
    try {
      await this.gateway.logout();
    } catch (ignored) {
      // The local session is still dropped deliberately.
    }
    this.context.clear();
    await this.storage.clear();
    this.stateValue = 'anonymous';
    this.checked = true;
  }

  async onUnauthorized(): Promise<void> {
    this.context.clear();
    await this.storage.clear();
    this.stateValue = 'anonymous';
    this.checked = true;
  }
}
