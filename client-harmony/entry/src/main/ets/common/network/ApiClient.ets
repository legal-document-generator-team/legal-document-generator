import { isApiPath, isBearerToken, isIdempotencyKey, isSecureOrigin, shouldClearSession } from './RequestPolicy';

export type ApiMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';

export interface ApiRequest {
  method: ApiMethod;
  path: string;
  jsonBody?: string;
  idempotencyKey?: string;
  binary?: boolean;
}

export interface TransportRequest {
  url: string;
  method: ApiMethod;
  token: string;
  jsonBody?: string;
  idempotencyKey?: string;
  binary: boolean;
}

export interface TransportResponse {
  status: number;
  body?: string | ArrayBuffer;
  contentType?: string;
  contentDisposition?: string;
  contentLength?: number;
  requestId?: string;
}

// Implementations must preserve TLS verification, reject redirects and never log request contents.
export interface ApiTransport {
  send(request: TransportRequest): Promise<TransportResponse>;
}

// Temporary in-memory session only. Secure persistence and restoration still require device verification.
export class MemorySession {
  private origin: string = '';
  private token: string = '';

  setToken(origin: string, token: string): void {
    if (!isSecureOrigin(origin) || !isBearerToken(token)) {
      throw new Error('Invalid session origin or token');
    }
    this.origin = origin;
    this.token = token;
  }

  getToken(origin: string): string {
    return origin === this.origin ? this.token : '';
  }

  clear(): void {
    this.origin = '';
    this.token = '';
  }
}

export class ApiClient {
  private origin: string;
  private transport: ApiTransport;
  private session: MemorySession;

  constructor(origin: string, transport: ApiTransport, session: MemorySession) {
    if (!isSecureOrigin(origin)) {
      throw new Error('An HTTPS origin without a path is required');
    }
    this.origin = origin;
    this.transport = transport;
    this.session = session;
  }

  async request(request: ApiRequest): Promise<TransportResponse> {
    if (!isApiPath(request.path)) {
      throw new Error('Invalid API path');
    }
    if (request.method === 'GET' && request.jsonBody !== undefined) {
      throw new Error('GET requests cannot contain a body');
    }
    if (request.idempotencyKey !== undefined && !isIdempotencyKey(request.idempotencyKey)) {
      throw new Error('Invalid idempotency key');
    }
    const anonymous = request.method === 'POST' &&
      (request.path === '/api/v1/sessions' || request.path === '/api/v1/accounts');
    const token = anonymous ? '' : this.session.getToken(this.origin);
    if (!anonymous && token.length === 0) {
      throw new Error('No active session');
    }
    const outgoing: TransportRequest = {
      url: this.origin + request.path,
      method: request.method,
      token: token,
      jsonBody: request.jsonBody,
      idempotencyKey: request.idempotencyKey,
      binary: request.binary === true
    };
    // No automatic retries: a timed-out write may already have been accepted.
    const response = await this.transport.send(outgoing);
    if (shouldClearSession(response.status, token, this.session.getToken(this.origin)) ||
      (response.status === 204 && request.method === 'DELETE' &&
        request.path === '/api/v1/sessions/current' && token === this.session.getToken(this.origin))) {
      this.session.clear();
    }
    if (response.status === 204) {
      return { status: 204 };
    }
    return response;
  }
}
