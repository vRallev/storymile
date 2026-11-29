(() => {
  const workers = navigator.serviceWorker;
  if (!workers) return;

  const script = new URL('episode-media-worker.js', document.baseURI);
  const route = new URL('episode-media/', script);
  const sources = new Map();

  function isAvailable() {
    return workers.controller?.scriptURL === script.href;
  }

  workers.addEventListener('message', (event) => {
    const request = event.data;
    const port = event.ports[0];
    if (event.source !== workers.controller || !port || request?.kind !== 'storymile-episode-media-v1') return;
    const source = sources.get(request.token);
    if (!source) {
      port.postMessage({ error: 'The episode is no longer open.' });
      port.close();
      return;
    }

    let closed = false;
    let cancel;

    function close(response, transfer = []) {
      if (closed) return;
      closed = true;
      source.requests.delete(abort);
      if (response) port.postMessage(response, transfer);
      port.close();
    }

    function abort() {
      close({ error: 'The episode request was canceled.' });
      cancel?.();
    }

    port.onmessage = abort;
    source.requests.add(abort);
    const reply = {
      onCancel(callback) { cancel = callback; },
      info(length, contentType) { close({ length, contentType }); },
      bytes(bytes) { close({ bytes }, [bytes.buffer]); },
      fail(message) { close({ error: message }); },
    };
    if (request.type === 'info') source.info(reply);
    else if (request.type === 'read') source.read(request.position, request.size, reply);
    else reply.fail('Unknown episode request.');
  });

  globalThis.storymileEpisodeMedia = {
    isAvailable,
    open(info, read, onClose) {
      if (!isAvailable()) return null;
      const token = crypto.randomUUID();
      const requests = new Set();
      sources.set(token, { info, read, requests });
      return {
        url: new URL(token, route).href,
        close() {
          if (!sources.delete(token)) return;
          for (const abort of requests) abort();
          onClose();
        },
      };
    },
  };

  workers.register(script).catch(() => {
    // Playback can use the publisher URL in browsers which disable service workers.
  });
})();
