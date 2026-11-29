import { ApiClient, MemorySession } from './ApiClient';
import { HarmonyHttpTransport } from './HarmonyHttpTransport';

// The caller supplies the HTTPS origin after the deployment and certificate are configured.
export class AppServices {
  static session: MemorySession = new MemorySession();

  static apiClient(origin: string): ApiClient {
    return new ApiClient(origin, new HarmonyHttpTransport(), AppServices.session);
  }
}
