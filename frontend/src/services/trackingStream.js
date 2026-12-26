import { API_BASE_URL } from '../api/client';
import { getAccessToken } from './authStorage';

/**
 * Parses raw SSE chunk text into structured { id, event, data } frames.
 */
export function parseSseFrames(buffer) {
  const normalized = buffer.replace(/\r\n/g, '\n');
  const blocks = normalized.split('\n\n');
  const remainder = blocks.pop() ?? '';
  const frames = [];

  for (const block of blocks) {
    if (!block.trim()) continue;
    let id = null;
    let event = 'message';
    const dataLines = [];

    for (const line of block.split('\n')) {
      if (line.startsWith(':')) continue;
      if (line.startsWith('id:')) id = line.slice(3).trim();
      else if (line.startsWith('event:')) event = line.slice(6).trim();
      else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim());
    }

    if (dataLines.length > 0) {
      const rawData = dataLines.join('\n');
      let parsed = rawData;
      try {
        parsed = JSON.parse(rawData);
      } catch {
        // Keep raw text when not JSON
      }
      frames.push({ id, event, data: parsed });
    }
  }

  return { frames, remainder };
}

/**
 * Connects to GET /api/orders/{id}/track using fetch streaming so the JWT stays strictly
 * in the Authorization header (never exposed in URL query strings).
 */
export function subscribeOrderTracking({
  orderId,
  onEvent,
  onStateChange,
  onError,
  fetchImpl = fetch,
  maxRetries = 5,
}) {
  let closed = false;
  let lastEventId = null;
  let retryCount = 0;
  let controller = null;
  let retryTimer = null;

  const connect = async () => {
    if (closed) return;
    controller = new AbortController();
    onStateChange?.(retryCount > 0 ? 'RECONNECTING' : 'CONNECTING');

    const headers = { Accept: 'text/event-stream' };
    const token = getAccessToken();
    if (token) headers.Authorization = `Bearer ${token}`;
    if (lastEventId) headers['Last-Event-ID'] = lastEventId;

    try {
      const response = await fetchImpl(`${API_BASE_URL}/api/orders/${orderId}/track`, {
        method: 'GET',
        headers,
        signal: controller.signal,
      });

      if (!response.ok || !response.body) {
        throw new Error(`Tracking stream returned HTTP ${response.status}`);
      }

      retryCount = 0;
      onStateChange?.('CONNECTED');

      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = '';

      while (!closed) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        const { frames, remainder } = parseSseFrames(buffer);
        buffer = remainder;
        for (const frame of frames) {
          if (frame.id) lastEventId = frame.id;
          onEvent?.(frame);
        }
      }

      if (!closed) {
        scheduleReconnect();
      }
    } catch (err) {
      if (closed || err?.name === 'AbortError') return;
      onError?.(err.message || 'Tracking connection interrupted');
      scheduleReconnect();
    }
  };

  const scheduleReconnect = () => {
    if (closed || retryCount >= maxRetries) {
      onStateChange?.('DISCONNECTED');
      return;
    }
    retryCount += 1;
    onStateChange?.('RECONNECTING');
    const delayMs = Math.min(1000 * 2 ** (retryCount - 1), 15000);
    retryTimer = setTimeout(connect, delayMs);
  };

  connect();

  return () => {
    closed = true;
    if (retryTimer) clearTimeout(retryTimer);
    if (controller) controller.abort();
    onStateChange?.('CLOSED');
  };
}
