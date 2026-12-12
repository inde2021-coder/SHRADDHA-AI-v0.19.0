import { createPublicKey, verify as verifySignature } from 'node:crypto';

const FIREBASE_CERT_URL = 'https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com';
let certificateCache = null;
let certificateCacheUntil = 0;

function decodeJsonSegment(segment, label) {
  try {
    return JSON.parse(Buffer.from(segment, 'base64url').toString('utf8'));
  } catch {
    throw new Error(`Firebase ID token ${label} is malformed`);
  }
}

async function loadCertificates(fetchImpl, now) {
  if (certificateCache && now < certificateCacheUntil) return certificateCache;
  const response = await fetchImpl(FIREBASE_CERT_URL, {
    headers: { accept: 'application/json' },
    signal: AbortSignal.timeout(5000)
  });
  if (!response?.ok) throw new Error('Firebase signing certificates could not be retrieved');
  const certs = await response.json();
  if (!certs || typeof certs !== 'object' || Array.isArray(certs)) {
    throw new Error('Firebase signing certificate response is invalid');
  }
  const usable = Object.fromEntries(
    Object.entries(certs).filter(([kid, pem]) =>
      /^[A-Za-z0-9_-]{1,128}$/.test(kid) && typeof pem === 'string' && (pem.includes('BEGIN CERTIFICATE') || pem.includes('BEGIN PUBLIC KEY'))
    )
  );
  if (Object.keys(usable).length === 0) throw new Error('No valid Firebase signing certificates were returned');
  const cacheControl = response.headers?.get?.('cache-control') || '';
  const match = cacheControl.match(/max-age=(\d+)/i);
  const maxAgeSeconds = match ? Math.max(0, Math.min(Number(match[1]), 21600)) : 3600;
  certificateCache = usable;
  certificateCacheUntil = now + maxAgeSeconds * 1000;
  return usable;
}

/**
 * Verify a Firebase Authentication ID token against Google's rotating public
 * certificates and the configured Firebase project. No service-account secret
 * is required for authentication-only endpoints such as /api/chat.
 */
export async function verifyFirebaseIdToken(idToken, {
  projectId,
  fetchImpl = globalThis.fetch,
  now = Date.now()
} = {}) {
  if (typeof projectId !== 'string' || !/^[a-z][a-z0-9-]{4,28}[a-z0-9]$/.test(projectId)) {
    throw new Error('Firebase project ID is not configured correctly');
  }
  if (typeof idToken !== 'string' || idToken.length === 0 || idToken.length > 8192) {
    throw new Error('Firebase user ID token is required');
  }
  const parts = idToken.split('.');
  if (parts.length !== 3 || parts.some(part => !part)) throw new Error('Firebase ID token is malformed');
  const header = decodeJsonSegment(parts[0], 'header');
  const claims = decodeJsonSegment(parts[1], 'payload');
  if (header.alg !== 'RS256' || typeof header.kid !== 'string' || !/^[A-Za-z0-9_-]{1,128}$/.test(header.kid)) {
    throw new Error('Firebase ID token signing algorithm or key ID is invalid');
  }
  const certificates = await loadCertificates(fetchImpl, now);
  const certificate = certificates[header.kid];
  if (!certificate) throw new Error('Firebase ID token signing key is not recognized');
  let publicKey;
  try {
    publicKey = createPublicKey(certificate);
  } catch {
    throw new Error('Firebase ID token signing certificate is invalid');
  }
  const signingInput = Buffer.from(parts[0] + '.' + parts[1], 'ascii');
  const signature = Buffer.from(parts[2], 'base64url');
  if (signature.length === 0 || !verifySignature('RSA-SHA256', signingInput, publicKey, signature)) {
    throw new Error('Firebase ID token signature is invalid');
  }
  const nowSeconds = Math.floor(now / 1000);
  const expectedIssuer = 'https://securetoken.google.com/' + projectId;
  if (claims.aud !== projectId || claims.iss !== expectedIssuer) {
    throw new Error('Firebase ID token belongs to a different project');
  }
  if (typeof claims.sub !== 'string' || claims.sub.length === 0 || claims.sub.length > 128) {
    throw new Error('Firebase ID token user identity is invalid');
  }
  if (!Number.isFinite(claims.exp) || claims.exp <= nowSeconds ||
      !Number.isFinite(claims.iat) || claims.iat > nowSeconds + 60 ||
      !Number.isFinite(claims.auth_time) || claims.auth_time > nowSeconds + 60) {
    throw new Error('Firebase ID token is expired or has invalid timestamps');
  }
  return claims;
}

export function resetFirebaseCertificateCacheForTests() {
  certificateCache = null;
  certificateCacheUntil = 0;
}
