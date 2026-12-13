import { createHmac } from 'node:crypto';

const MAX_TTL_SECONDS = 15 * 60;

export function createTurnCredentials({ secret, subject, now = Date.now(), ttlSeconds = 600, urls = [] }) {
  if (typeof secret !== 'string' || secret.length < 32) throw new Error('TURN_SHARED_SECRET must contain at least 32 characters');
  if (typeof subject !== 'string' || !/^[A-Za-z0-9_-]{1,80}$/.test(subject)) throw new Error('TURN credential subject is invalid');
  if (!Number.isFinite(now) || now < 0) throw new Error('Clock value is invalid');
  if (!Number.isInteger(ttlSeconds) || ttlSeconds < 60 || ttlSeconds > MAX_TTL_SECONDS) throw new Error('TURN credential TTL must be between 60 and 900 seconds');
  const safeUrls = [...new Set(urls)].filter(value => typeof value === 'string' && /^(turn|turns):[A-Za-z0-9.:[\]-]+(?::\d+)?(?:\?transport=(udp|tcp))?$/.test(value)).slice(0, 8);
  if (!safeUrls.length) throw new Error('At least one valid TURN URL is required');
  const expiresAt = Math.floor(now / 1000) + ttlSeconds;
  const username = `${expiresAt}:${subject}`;
  const credential = createHmac('sha1', secret).update(username).digest('base64');
  return { urls: safeUrls, username, credential, expiresAt };
}

export function buildIceServerResponse({ turnSecret, turnUrls, subject, now = Date.now(), ttlSeconds = 600 }) {
  const stun = [{ urls: ['stun:stun.l.google.com:19302'] }];
  if (!turnSecret || !Array.isArray(turnUrls) || turnUrls.length === 0) {
    return { iceServers: stun, relayAvailable: false, expiresAt: null };
  }
  const turn = createTurnCredentials({ secret: turnSecret, subject, now, ttlSeconds, urls: turnUrls });
  return { iceServers: [...stun, { urls: turn.urls, username: turn.username, credential: turn.credential }], relayAvailable: true, expiresAt: turn.expiresAt };
}
