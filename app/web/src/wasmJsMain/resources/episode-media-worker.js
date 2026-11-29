const route = new URL('episode-media/', self.registration.scope).pathname;
const chunkSize = 64 * 1024;

self.addEventListener('install', (event) => event.waitUntil(self.skipWaiting()));
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()));

self.addEventListener('fetch', (event) => {
  const url = new URL(event.request.url);
  if (url.origin !== self.location.origin || !url.pathname.startsWith(route)) return;
  const token = url.pathname.slice(route.length);
  if (!/^[a-f\d-]{36}$/.test(token)) return;

  event.respondWith(serveEpisode(event, token));
});

async function serveEpisode(event, token) {
  const { request, clientId } = event;
  const abort = new AbortController();
  const onAbort = () => stop();

  function stop() {
    request.signal.removeEventListener('abort', onAbort);
    abort.abort();
  }

  request.signal.addEventListener('abort', onAbort, { once: true });
  if (request.signal.aborted) stop();
  try {
    const client = await self.clients.get(clientId);
    if (!client || !['GET', 'HEAD'].includes(request.method)) throw new Error('Invalid episode request.');
    const ask = (message) => askPage(client, token, message, abort.signal);
    const info = await ask({ type: 'info' });
    const length = Number.isSafeInteger(info.length) && info.length >= 0 ? info.length : null;
    const range = length === null || request.method === 'HEAD'
      ? null
      : parseRange(request.headers.get('Range'), length);
    const headers = new Headers({ 'Cache-Control': 'no-store' });
    if (info.contentType) headers.set('Content-Type', info.contentType);
    if (length !== null) headers.set('Accept-Ranges', 'bytes');
    if (range === false) {
      headers.set('Content-Range', `bytes */${length}`);
      stop();
      return new Response(null, { status: 416, headers });
    }

    let position = range?.start ?? 0;
    const end = range?.end ?? length;
    if (range) headers.set('Content-Range', `bytes ${position}-${end - 1}/${length}`);
    if (end !== null) headers.set('Content-Length', end - position);
    const options = { status: range ? 206 : 200, headers };
    if (request.method === 'HEAD' || position === end) {
      stop();
      return new Response(null, options);
    }

    const body = new ReadableStream({
      async pull(controller) {
        try {
          const size = end === null ? chunkSize : Math.min(chunkSize, end - position);
          const { bytes } = await ask({ type: 'read', position, size });
          if (!(bytes instanceof Uint8Array) || bytes.length > size || (bytes.length === 0 && end !== null)) {
            throw new Error('The episode ended before the requested bytes arrived.');
          }
          if (bytes.length > 0) controller.enqueue(bytes);
          position += bytes.length;
          if (bytes.length === 0 || position === end) {
            controller.close();
            stop();
          }
        } catch (error) {
          controller.error(error);
          stop();
        }
      },
      cancel: stop,
    });
    return new Response(body, options);
  } catch (_) {
    stop();
    return new Response(null, { status: 502, headers: { 'Cache-Control': 'no-store' } });
  }
}

function parseRange(header, length) {
  if (!header) return null;
  const match = /^bytes=(\d*)-(\d*)$/i.exec(header);
  if (!match || length === 0 || (!match[1] && !match[2])) return false;
  if (!match[1]) {
    const suffix = Number(match[2]);
    return suffix > 0 ? { start: Math.max(0, length - suffix), end: length } : false;
  }
  const start = Number(match[1]);
  const last = match[2] ? Number(match[2]) : length - 1;
  return start < length && start <= last ? { start, end: Math.min(length, last + 1) } : false;
}

function askPage(client, token, message, signal) {
  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(signal.reason);
      return;
    }

    const channel = new MessageChannel();
    const timeout = setTimeout(() => {
      cancel(new Error('The episode request timed out.'));
    }, 25_000);
    const onAbort = () => cancel(signal.reason);

    function close() {
      clearTimeout(timeout);
      signal.removeEventListener('abort', onAbort);
      channel.port1.close();
    }

    function cancel(error) {
      channel.port1.postMessage('cancel');
      close();
      reject(error);
    }

    signal.addEventListener('abort', onAbort, { once: true });
    channel.port1.onmessage = ({ data }) => {
      close();
      if (data.error) reject(new Error(data.error));
      else resolve(data);
    };
    client.postMessage({ ...message, kind: 'storymile-episode-media-v1', token }, [channel.port2]);
  });
}
