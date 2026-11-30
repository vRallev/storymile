package software.ralf.storymile.player

import kotlin.js.JsAny

internal external interface BrowserAudioTransport : JsAny {
  fun prepareForPlayback()

  fun load(source: String, managed: BrowserEpisodeSource?)

  fun clear()

  fun play()

  fun pause()

  fun seekTo(seconds: Double, requestId: Int)

  fun setSpeed(speed: Double)

  fun close()
}

@JsFun(
  """(onState) => {
    // Keep the element so its user-gesture permission survives episode changes.
    const audio = new Audio();
    audio.preload = 'auto';
    audio.preservesPitch = true;
    let source = null;
    let managed = null;
    let expectedSource = '';
    let closed = false;
    let generation = 0;
    let playRequest = 0;
    let playWhenReady = false;
    let playing = false;
    let pendingSeek = null;
    let appliedSeekRequestId = 0;
    let error = null;
    const listeners = [];

    function isCurrent() {
      return !closed && source !== null && audio.currentSrc === expectedSource;
    }
    function emit() {
      if (closed) return;
      const current = isCurrent();
      const position = current && Number.isFinite(audio.currentTime) ? audio.currentTime : 0;
      const duration = current && Number.isFinite(audio.duration) ? audio.duration : 0;
      onState(source, Math.max(0, position), Math.max(0, duration),
        current && playing && !audio.paused && !audio.ended,
        playWhenReady && !(current && audio.ended) && error === null,
        current && audio.readyState >= 1, current && audio.ended, error, appliedSeekRequestId);
    }
    function listen(name, callback) {
      audio.addEventListener(name, callback);
      listeners.push([name, callback]);
    }
    function seek() {
      if (!isCurrent() || audio.readyState < 1 || pendingSeek === null) return;
      const { seconds, requestId } = pendingSeek;
      const limit = Number.isFinite(audio.duration) ? audio.duration : seconds;
      audio.currentTime = Math.max(0, Math.min(seconds, limit));
      appliedSeekRequestId = requestId;
      pendingSeek = null;
    }
    listen('loadedmetadata', () => {
      if (!isCurrent()) return;
      seek();
      emit();
    });
    for (const name of ['durationchange', 'timeupdate', 'seeked', 'canplay']) {
      listen(name, () => { if (isCurrent()) emit(); });
    }
    listen('playing', () => {
      if (!isCurrent() || audio.paused || audio.ended) return;
      playing = true;
      emit();
    });
    listen('pause', () => {
      if (!isCurrent() || !audio.paused) return;
      if (managed && audio.error) return;
      playWhenReady = false;
      playing = false;
      emit();
    });
    listen('waiting', () => {
      if (!isCurrent() || audio.readyState >= 3) return;
      playing = false;
      emit();
    });
    listen('ended', () => {
      if (!isCurrent() || !audio.ended) return;
      playWhenReady = false;
      playing = false;
      emit();
    });
    listen('error', () => {
      if (closed || source === null || audio.src !== expectedSource || !audio.error) return;
      if (usePublisherSource()) return;
      playWhenReady = false;
      playing = false;
      error = audio.error.message || 'Audio playback failed (code ' + audio.error.code + ').';
      emit();
    });
    function releaseManagedSource() {
      const previous = managed;
      managed = null;
      previous?.close();
    }
    function setAudioSource(value) {
      generation++;
      playRequest++;
      expectedSource = '';
      playing = false;
      appliedSeekRequestId = 0;
      audio.pause();
      expectedSource = new URL(value, document.baseURI).href;
      audio.src = value;
      audio.load();
    }
    function usePublisherSource() {
      if (!managed) return false;
      if (pendingSeek === null && Number.isFinite(audio.currentTime) && audio.currentTime > 0) {
        pendingSeek = { seconds: audio.currentTime, requestId: appliedSeekRequestId };
      }
      releaseManagedSource();
      setAudioSource(source);
      if (playWhenReady) requestPlayback();
      else emit();
      return true;
    }
    function requestPlayback() {
      const currentGeneration = generation;
      const currentRequest = ++playRequest;
      playWhenReady = true;
      error = null;
      function failed(failure) {
        if (closed || generation !== currentGeneration || playRequest !== currentRequest) return;
        if (failure.name !== 'NotAllowedError' && usePublisherSource()) return;
        playWhenReady = false;
        playing = false;
        error = failure.message || 'Audio playback could not start.';
        emit();
      }
      // Calling play here keeps the browser's transient user activation.
      try { audio.play().catch(failed); } catch (failure) { failed(failure); }
      emit();
    }
    function releaseSource() {
      generation++;
      playRequest++;
      source = null;
      expectedSource = '';
      playWhenReady = false;
      playing = false;
      pendingSeek = null;
      appliedSeekRequestId = 0;
      error = null;
      releaseManagedSource();
      audio.pause();
      audio.removeAttribute('src');
      audio.load();
    }
    return {
      prepareForPlayback() {
        // Loading the empty element during the click grants WebKit permission to play it later.
        if (!closed && source === null) audio.load();
      },
      load(value, nextManaged) {
        if (closed) {
          nextManaged?.close();
          return;
        }
        releaseManagedSource();
        managed = nextManaged;
        playWhenReady = false;
        pendingSeek = null;
        error = null;
        source = value;
        setAudioSource(managed?.url ?? value);
        emit();
      },
      clear() {
        if (closed) return;
        releaseSource();
        emit();
      },
      play() {
        if (closed || source === null) return;
        requestPlayback();
      },
      pause() {
        if (closed) return;
        playRequest++;
        playWhenReady = false;
        audio.pause();
        playing = false;
        emit();
      },
      seekTo(seconds, requestId) {
        if (closed || source === null) return;
        pendingSeek = { seconds: Math.max(0, seconds), requestId };
        seek();
        emit();
      },
      setSpeed(speed) {
        if (closed) return;
        audio.preservesPitch = true;
        audio.defaultPlaybackRate = speed;
        audio.playbackRate = speed;
      },
      close() {
        if (closed) return;
        closed = true;
        for (const [name, callback] of listeners) audio.removeEventListener(name, callback);
        releaseSource();
      }
    };
  }""",
)
internal external fun createBrowserAudioTransport(
  onState: (String?, Double, Double, Boolean, Boolean, Boolean, Boolean, String?, Int) -> Unit,
): BrowserAudioTransport
