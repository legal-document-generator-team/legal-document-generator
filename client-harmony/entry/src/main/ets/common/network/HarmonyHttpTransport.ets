import { http } from '@kit.NetworkKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { util } from '@kit.ArkTS';
import { rcp } from '@kit.RemoteCommunicationKit';
import { ApiTransport, TransportRequest, TransportResponse } from './ApiClient';
import { D01_DEPLOYMENT_TRUST } from './D01DeploymentTrust';
import { deploymentCaForRequest, safeHeaderValue } from './RequestPolicy';

class RejectRedirect implements http.HttpInterceptor {
  interceptorType: http.InterceptorType = http.InterceptorType.REDIRECTION;

  async interceptorHandle(_request: http.HttpRequestContext, _response: http.HttpResponse): Promise<boolean> {
    return false;
  }
}

function methodFor(method: 'GET' | 'POST' | 'PUT' | 'DELETE'): http.RequestMethod {
  switch (method) {
    case 'GET': return http.RequestMethod.GET;
    case 'POST': return http.RequestMethod.POST;
    case 'PUT': return http.RequestMethod.PUT;
    case 'DELETE': return http.RequestMethod.DELETE;
  }
}

export class HarmonyHttpTransport implements ApiTransport {
  async send(input: TransportRequest): Promise<TransportResponse> {
    if (input.method === 'GET' && input.jsonBody !== undefined) {
      throw new TransportFailure('invalid_request');
    }
    const headers: Record<string, string> = { 'Content-Type': 'application/json' };
    if (input.token.length > 0) headers['Authorization'] = 'Bearer ' + input.token;
    if (input.idempotencyKey !== undefined) headers['Idempotency-Key'] = input.idempotencyKey;
    const deploymentCa = deploymentCaForRequest(D01_DEPLOYMENT_TRUST, input.url);
    try {
      if (input.method === 'PATCH') return await this.sendPatch(input, headers, deploymentCa);
      return await this.sendHttp(input, methodFor(input.method), headers, deploymentCa);
    } catch (error) {
      const code = (error as BusinessError).code;
      // Publish stable categories only, without platform exceptions, URLs or credentials.
      if (code === 2300060 || code === 2300077 || code === 1007900060 || code === 1007900077) {
        throw new TransportFailure('certificate');
      }
      throw new TransportFailure('network');
    }
    const headers: Record<string, string> = { 'Content-Type': 'application/json' };
    if (input.token.length > 0) {
      headers['Authorization'] = 'Bearer ' + input.token;
    }
    if (input.idempotencyKey !== undefined) {
      headers['Idempotency-Key'] = input.idempotencyKey;
    }
    const deploymentCa = deploymentCaForRequest(D01_DEPLOYMENT_TRUST, input.url);
    try {
      if (input.method === 'PATCH') {
        return await this.sendPatch(input, headers, deploymentCa);
      }
      return await this.sendWithNetworkKit(input, methodFor(input.method), headers, deploymentCa);
    } catch (error) {
      const code = (error as BusinessError).code;
      if (code === 2300060 || code === 2300077 || code === 1007900060 || code === 1007900077) {
        throw new Error('无法验证服务端证书，请核对 HTTPS 地址和应用的证书配置。');
      }
      // Do not surface URLs, tokens, document content or platform exception details.
      throw new Error('Network request failed');
    }
  }

  private async sendWithNetworkKit(input: TransportRequest, method: http.RequestMethod,
    headers: Record<string, string>, deploymentCa: string | undefined): Promise<TransportResponse> {
    const request = http.createHttp();
    try {
      const interceptors = new http.HttpInterceptorChain();
      if (!interceptors.addChain([new RejectRedirect()]) || !interceptors.apply(request)) {
        throw new Error('Cannot configure redirect policy');
      }
      const options: http.HttpRequestOptions = {
        method: method,
        header: headers,
        usingCache: false,
        connectTimeout: 10000,
        readTimeout: 30000,
        expectDataType: input.binary ? http.HttpDataType.ARRAY_BUFFER : http.HttpDataType.STRING
      };
      if (deploymentCa !== undefined) {
        options.caData = deploymentCa;
      }
      if (input.jsonBody !== undefined) {
        options.extraData = input.jsonBody;
      }
      // HarmonyOS applies the redirect interceptor to the callback overload.
      const response = await new Promise<http.HttpResponse>((resolve, reject) => {
        request.request(input.url, options, (error, result) => {
          if (error) {
            reject(error);
          } else {
            resolve(result);
          }
        });
      });
      if (response.responseCode === 204) {
        return { status: 204 };
      }
      if (typeof response.result === 'string' || response.result instanceof ArrayBuffer) {
        let responseHeaders: Record<string, string>;
        if (typeof response.header === 'string') {
          responseHeaders = JSON.parse(response.header) as Record<string, string>;
        } else {
          responseHeaders = response.header as Record<string, string>;
        }
        return this.responseFor(response.responseCode, responseHeaders, response.result, input.binary);
      }
      throw new Error('Unexpected response type');
    } finally {
      request.destroy();
    }
  }

  private async sendPatch(input: TransportRequest, headers: Record<string, string>,
    deploymentCa: string | undefined): Promise<TransportResponse> {
    // Remote Communication Kit supports PATCH on the project's pre-26 devices.
    const security: rcp.SecurityConfiguration = {};
    if (deploymentCa !== undefined) {
      security.remoteValidation = { content: deploymentCa };
    }
    const session = rcp.createSession({
      requestConfiguration: { transfer: { autoRedirect: false, timeout: { connectMs: 10000, transferMs: 30000 } },
        security: security }
    });
    try {
      const response = await session.fetch(new rcp.Request(input.url, 'PATCH', headers, input.jsonBody));
      if (response.statusCode === 204) {
        return { status: 204 };
      }
      return this.responseFor(response.statusCode, response.headers, response.body, input.binary);
    } finally {
      session.close();
    }
  }

  private responseFor(status: number, headers: Record<string, string | string[] | undefined>,
    body: string | ArrayBuffer | undefined, binary: boolean): TransportResponse {
    const contentType = safeHeaderValue(headers, 'content-type');
    const parsedLength = Number(safeHeaderValue(headers, 'content-length'));
    // Binary operations can return a JSON error that the caller needs to parse.
    if (body instanceof ArrayBuffer && (!binary || contentType.toLowerCase().startsWith('application/json'))) {
      body = util.TextDecoder.create('utf-8').decodeToString(new Uint8Array(body));
    }
    return {
      status: status,
      body: body,
      contentType: contentType,
      contentDisposition: safeHeaderValue(headers, 'content-disposition'),
      contentLength: Number.isFinite(parsedLength) && parsedLength >= 0 ? parsedLength : 0,
      requestId: safeHeaderValue(headers, 'x-request-id')
    };
  }
}
