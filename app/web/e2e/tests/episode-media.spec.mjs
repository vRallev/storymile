import { expect, test } from '@playwright/test';

const audioFixture = 'composeResources/software.ralf.storymile.podcast.impl.fake.generated.resources/files/test-episodes/test-episode-1.mp3';

test('the media worker serves ranges and streams audio to the browser player', async ({ page }) => {
  await page.goto('/index.html');
  await expect.poll(() => page.evaluate(() => window.storymileEpisodeMedia?.isAvailable())).toBe(true);

  const result = await page.evaluate(async (audioFixture) => {
    const response = await fetch(audioFixture);
    const episode = new Uint8Array(await response.arrayBuffer());
    const source = window.storymileEpisodeMedia.open(
      (reply) => reply.info(episode.length, 'audio/mpeg'),
      (position, size, reply) => reply.bytes(episode.slice(position, position + size)),
      () => {},
    );
    const audio = new Audio();
    try {
      const partial = await fetch(source.url, { headers: { Range: 'bytes=12-23' } });
      const bytes = Array.from(new Uint8Array(await partial.arrayBuffer()));
      const invalid = await fetch(source.url, { headers: { Range: `bytes=${episode.length}-` } });
      const metadata = new Promise((resolve, reject) => {
        audio.addEventListener('loadedmetadata', resolve, { once: true });
        audio.addEventListener('error', () => reject(new Error(audio.error.message)), { once: true });
      });
      audio.src = source.url;
      await metadata;

      return {
        matched: bytes.every((byte, index) => byte === episode[index + 12]),
        size: bytes.length,
        rangeStatus: partial.status,
        rangeHeader: partial.headers.get('Content-Range') === `bytes 12-23/${episode.length}`,
        invalidStatus: invalid.status,
        hasDuration: audio.duration > 0,
      };
    } finally {
      audio.removeAttribute('src');
      audio.load();
      source.close();
    }
  }, audioFixture);

  expect(result).toEqual({
    matched: true,
    size: 12,
    rangeStatus: 206,
    rangeHeader: true,
    invalidStatus: 416,
    hasDuration: true,
  });
});

for (const readable of [true, false]) {
  test(readable ? 'real playback reads a CORS-enabled episode through Storymile' : 'real playback falls back when the publisher blocks CORS', async ({ page, request }) => {
    const feedUrl = 'https://feeds.example.invalid/podcast.xml';
    const publisherUrl = 'https://podcast.example.invalid/episode.mp3';
    const episode = await (await request.get('/' + audioFixture)).body();
    const audioRequests = [];

    await page.addInitScript(() => {
      window.Audio = new Proxy(window.Audio, {
        construct(target, args) {
          const audio = Reflect.construct(target, args);
          window.storymileTestAudio = audio;
          return audio;
        },
      });
    });
    await page.route('https://itunes.apple.com/us/rss/toppodcasts/limit=200/json', route => route.fulfill({
      contentType: 'application/json',
      headers: { 'Access-Control-Allow-Origin': '*' },
      json: { feed: { entry: [{
        id: { attributes: { 'im:id': '123' }, label: 'https://example.invalid/podcast' },
        'im:name': { label: 'Test Podcast' },
        'im:artist': { label: 'Test Publisher' },
      }] } },
    }));
    await page.route('https://itunes.apple.com/lookup?*', route => route.fulfill({
      contentType: 'application/json',
      headers: { 'Access-Control-Allow-Origin': '*' },
      json: { results: [{ collectionId: 123, collectionName: 'Test Podcast', feedUrl }] },
    }));
    await page.route(feedUrl, route => route.fulfill({
      contentType: 'application/rss+xml',
      headers: { 'Access-Control-Allow-Origin': '*' },
      body: `<rss version="2.0"><channel><title>Test Podcast</title><item>
        <guid>episode-1</guid><title>A real episode</title>
        <enclosure url="${publisherUrl}" type="audio/mpeg" />
      </item></channel></rss>`,
    }));
    await page.route(publisherUrl, route => {
      audioRequests.push(route.request().resourceType());
      return route.fulfill({
        contentType: 'audio/mpeg',
        // Playwright adds a permissive CORS header when a fulfilled response omits it.
        headers: { 'Access-Control-Allow-Origin': readable ? '*' : 'https://other.example.invalid' },
        body: episode,
      });
    });

    await page.goto('/index.html');
    await expect.poll(() => page.evaluate(() => window.storymileEpisodeMedia?.isAvailable())).toBe(true);
    const discover = page.locator('[id="home-discover"]');
    await expect(discover).toBeVisible();
    await discover.click({ force: true });
    const row = page.locator('[id="episode-0"]');
    await expect(row).toContainText('A real episode');
    await row.click({ force: true });
    const queue = page.locator('[id="episode-details-add-to-queue"]');
    if (readable) {
      await expect(queue).toContainText('Add to queue');
      const playNow = page.locator('[id="episode-details-play"]');
      await expect(playNow).toBeVisible();
      await playNow.click({ force: true });
      await expect(queue).toContainText('In queue');
    } else {
      await expect(queue).toBeVisible();
      await queue.click({ force: true });
      const play = page.locator('[id="playback-bar-play-pause"][aria-label="Play"]');
      await expect(play).toBeVisible();
      await play.click({ force: true });
    }

    await expect.poll(() => page.evaluate(() => {
      const audio = window.storymileTestAudio;
      return {
        playing: Boolean(audio?.currentTime > 0 && !audio.paused),
        managed: audio?.src ? new URL(audio.src).pathname.startsWith('/episode-media/') : false,
        error: audio?.error?.message ?? null,
      };
    })).toEqual({ playing: true, managed: readable, error: null });
    expect(audioRequests).toContain('fetch');
    if (readable) {
      expect(audioRequests).not.toContain('media');
    } else {
      expect(audioRequests).toContain('media');
    }
  });
}
