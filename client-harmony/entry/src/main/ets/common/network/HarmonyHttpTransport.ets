import { http } from '@kit.NetworkKit';
import { BusinessError, deviceInfo } from '@kit.BasicServicesKit';
import { util } from '@kit.ArkTS';
import { ApiMethod, ApiTransport, TransportRequest, TransportResponse } from './ApiClient';
import { D01_DEPLOYMENT_TRUST } from './D01DeploymentTrust';
import { deploymentCaForRequest, safeHeaderValue } from './RequestPolicy';

class RejectRedirect implements http.HttpInterceptor {
  interceptorType: http.InterceptorType = http.InterceptorType.REDIRECTION;

  async interceptorHandle(_request: http.HttpRequestContext, _response: http.HttpResponse): Promise<boolean> {
    return false;
  }
}

interface Headers {
  'Content-Type': string;
  Authorization?: string;
  'Idempotency-Key'?: string;
}

function methodFor(method: ApiMethod): http.RequestMethod {
  switch (method) {
    case 'GET': return http.RequestMethod.GET;
    case 'POST': return http.RequestMethod.POST;
    case 'PUT': return http.RequestMethod.PUT;
    case 'DELETE': return http.RequestMethod.DELETE;
    case 'PATCH':
      // The installed SDK marks PATCH as introduced in 26.0.0. Fail closed on
      // older devices instead of assuming an API 22 device supports it.
      if (typeof deviceInfo.apiAvailable !== 'function' || !deviceInfo.apiAvailable('26.0.0')) {
        throw new Error('PATCH requires a compatible HarmonyOS API; draft saving is unavailable');
      }
      return http.RequestMethod.PATCH;
  }
}

// This implementation requires API support for the redirect interceptor and PATCH.
// Compilation is not evidence of behaviour on a particular device / OS version.
export class HarmonyHttpTransport implements ApiTransport {
  async send(input: TransportRequest): Promise<TransportResponse> {
    if (input.method === 'GET' && input.jsonBody !== undefined) {
      throw new Error('GET requests cannot contain a body');
    }
    const method = methodFor(input.method);
    const request = http.createHttp();
    try {
      const interceptors = new http.HttpInterceptorChain();
      if (!interceptors.addChain([new RejectRedirect()]) || !interceptors.apply(request)) {
        throw new Error('Cannot configure redirect policy');
      }
      let headers: Headers;
      if (input.token.length > 0 && input.idempotencyKey !== undefined) {
        headers = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + input.token,
          'Idempotency-Key': input.idempotencyKey };
      } else if (input.token.length > 0) {
        headers = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + input.token };
      } else if (input.idempotencyKey !== undefined) {
        headers = { 'Content-Type': 'application/json', 'Idempotency-Key': input.idempotencyKey };
      } else {
        headers = { 'Content-Type': 'application/json' };
      }
      const options: http.HttpRequestOptions = {
        method: method,
        header: headers,
        usingCache: false,
        connectTimeout: 10000,
        readTimeout: 30000,
        expectDataType: input.binary ? http.HttpDataType.ARRAY_BUFFER : http.HttpDataType.STRING
      };
      const deploymentCa = deploymentCaForRequest(D01_DEPLOYMENT_TRUST, input.url);
      if (deploymentCa !== undefined) {
        options.caData = deploymentCa;
      }
      if (input.jsonBody !== undefined) {
        if (input.method === 'PATCH') {
          // PATCH is available only after methodFor's API 26.0.0 guard.
          options.body = input.jsonBody;
        } else {
          options.extraData = input.jsonBody;
        }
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
        const lengthHeader = safeHeaderValue(responseHeaders, 'content-length');
        const parsedLength: number = lengthHeader === '' ? 0 : Number(lengthHeader);
        const contentType: string = safeHeaderValue(responseHeaders, 'content-type');
        // A binary request can still receive a JSON error body; decode it so the
        // caller can map the documented error envelope instead of treating it as a file.
        let body: string | ArrayBuffer = response.result;
        if (input.binary && contentType.toLowerCase().startsWith('application/json') && body instanceof ArrayBuffer) {
          body = util.TextDecoder.create('utf-8').decodeToString(new Uint8Array(body));
        }
        return {
          status: response.responseCode,
          body: body,
          contentType: contentType,
          contentDisposition: safeHeaderValue(responseHeaders, 'content-disposition'),
          contentLength: Number.isFinite(parsedLength) && parsedLength >= 0 ? parsedLength : 0,
          requestId: safeHeaderValue(responseHeaders, 'x-request-id')
        };
      }
      throw new Error('Unexpected response type');
    } catch (error) {
      const code = (error as BusinessError).code;
      if (code === 2300060 || code === 2300077) {
        throw new Error('无法验证服务端证书，请核对 HTTPS 地址和应用的证书配置。');
      }
      // Do not surface URLs, tokens, document content or platform exception details.
      throw new Error('Network request failed');
    } finally {
      request.destroy();
    }
  }
}
