import type { DeploymentTrust } from './RequestPolicy';

// An isolated deployment build can supply its verified public PEM and exact HTTPS origin.
// The shared build uses the platform trust store.
export const D01_DEPLOYMENT_TRUST: DeploymentTrust | undefined = undefined;
