package software.ralf.storymile.player

import kotlin.js.JsAny

internal external interface TestBrowserAudio : JsAny {
  val loadCount: Int
  val playCount: Int
  val elementCount: Int
  val listenerCount: Int
  val speed: Double
  val preservesPitch: Boolean
  val source: String

  fun enableManagedPlayback()

  fun readManagedPrefix(size: Int)

  fun prepare(duration: Double)

  fun startPlaying()

  fun waitForData()

  fun nativePause()

  fun advance(position: Double)

  fun rejectPlay(index: Int, message: String)

  fun failMedia()

  fun finish()

  fun dispatchEnded()

  fun restore()
}

@JsFun(
  """() => {
    const originalAudio = globalThis.Audio;
    const originalEpisodeMedia = globalThis.storymileEpisodeMedia;
    const rejections = [];
    let audio;
    let readPrefix;
    let loadCount = 0;
    let elementCount = 0;
    class TestAudio {
      constructor() {
        audio = this;
        elementCount++;
        this.listeners = new Map();
        this.src = '';
        this.currentSrc = '';
        this.currentTime = 0;
        this.duration = NaN;
        this.readyState = 0;
        this.error = null;
        this.paused = true;
        this.ended = false;
        this.playbackRate = 1;
        this.defaultPlaybackRate = 1;
        this.preservesPitch = false;
      }
      addEventListener(name, callback) { this.listeners.set(name, callback); }
      removeEventListener(name) { this.listeners.delete(name); }
      dispatch(name) { this.listeners.get(name)?.(); }
      load() {
        loadCount++;
        this.currentSrc = '';
        this.currentTime = 0;
        this.duration = NaN;
        this.readyState = 0;
        this.error = null;
        this.ended = false;
        this.playbackRate = this.defaultPlaybackRate;
      }
      play() {
        this.paused = false;
        return { catch(callback) { rejections.push(callback); } };
      }
      pause() {
        this.paused = true;
        this.dispatch('pause');
      }
      removeAttribute(name) { if (name === 'src') this.src = ''; }
    }
    globalThis.Audio = TestAudio;
    return {
      get loadCount() { return loadCount; },
      get playCount() { return rejections.length; },
      get elementCount() { return elementCount; },
      get listenerCount() { return audio.listeners.size; },
      get speed() { return audio.playbackRate; },
      get preservesPitch() { return audio.preservesPitch; },
      get source() { return audio.src; },
      enableManagedPlayback() {
        globalThis.storymileEpisodeMedia = {
          isAvailable: () => true,
          open: (info, read, onClose) => {
            readPrefix = size => {
              const reply = { onCancel() {}, bytes() {}, fail(message) { throw Error(message); } };
              info({ ...reply, info() { read(0, size, reply); } });
            };
            return { url: new URL('episode-media/test', document.baseURI).href, close: onClose };
          },
        };
      },
      readManagedPrefix(size) { readPrefix(size); },
      prepare(duration) {
        audio.currentSrc = new URL(audio.src, document.baseURI).href;
        audio.duration = duration;
        audio.readyState = 4;
        audio.dispatch('loadedmetadata');
      },
      startPlaying() { audio.dispatch('playing'); },
      waitForData() {
        audio.readyState = 2;
        audio.dispatch('waiting');
      },
      nativePause() { audio.pause(); },
      advance(position) {
        audio.currentTime = position;
        audio.dispatch('timeupdate');
      },
      rejectPlay(index, message) { rejections[index](new Error(message)); },
      failMedia() {
        audio.error = { message: 'Episode fetch failed' };
        audio.dispatch('error');
      },
      finish() {
        audio.currentTime = audio.duration;
        audio.paused = true;
        audio.ended = true;
        audio.dispatch('ended');
      },
      dispatchEnded() { audio.dispatch('ended'); },
      restore() {
        globalThis.storymileEpisodeMedia = originalEpisodeMedia;
        globalThis.Audio = originalAudio;
      },
    };
  }""",
)
internal external fun installTestBrowserAudio(): TestBrowserAudio
