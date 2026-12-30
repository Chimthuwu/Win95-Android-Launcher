const test = require('node:test');
const assert = require('node:assert');
const p = require('../remote/protocol');
const { createMedia, parse } = require('../remote/media');

const b64 = (s) => Buffer.from(s, 'utf8').toString('base64');

test('media, volume and number pad keys have Windows key codes', () => {
  const codes = { VolumeMute: 173, VolumeDown: 174, VolumeUp: 175, MediaNext: 176, MediaPrev: 177, MediaStop: 178, MediaPlayPause: 179, Numpad0: 96, Numpad9: 105 };
  for (const [k, vk] of Object.entries(codes)) assert.deepStrictEqual(p.commands({ t: 'key', k }), [`K ${vk} 1`, `K ${vk} 0`], k);
  assert.deepStrictEqual(p.commands({ t: 'key', k: 'Numpad0', mods: ['ctrl'] }), ['K 17 1', 'K 96 1', 'K 96 0', 'K 17 0']);
});

test('media messages become helper commands; junk does nothing', () => {
  assert.deepStrictEqual(p.mediaCommands({ t: 'media', a: 'toggle' }), ['T toggle -']);
  assert.deepStrictEqual(p.mediaCommands({ t: 'media', a: 'next', id: 'Spotify.exe' }), [`T next ${b64('Spotify.exe')}`]);
  assert.deepStrictEqual(p.mediaCommands({ t: 'appvol', a: 'set', app: 'vlc', v: 250 }), [`V ${b64('vlc')} 100`]);
  assert.deepStrictEqual(p.mediaCommands({ t: 'appvol', a: 'mute', app: 'vlc', on: true }), [`U ${b64('vlc')} 1`]);
  assert.deepStrictEqual(p.mediaCommands({ t: 'audio', a: 'set', id: '{0.0}.{abc}' }), [`D ${b64('{0.0}.{abc}')}`]);
  assert.deepStrictEqual(p.mediaCommands({ t: 'media', a: 'seek', by: -10000 }), ['T seek - -10000']);
  const junk = [{ t: 'media', a: 'seek' }, { t: 'audio', a: 'set' }, { t: 'audio', a: 'cycle' }, null, {}, { t: 'media', a: 'rm' }, { t: 'appvol', a: 'set', app: 'vlc', v: 'loud' },
    { t: 'appvol', a: 'set', v: 5 }, { t: 'appvol', a: 'mute', app: 'vlc', on: 'yes' }, { t: 'appvol', a: 'set', app: 'x'.repeat(300), v: 5 }];
  for (const bad of junk) assert.deepStrictEqual(p.mediaCommands(bad), [], JSON.stringify(bad));
});

test("a player's app id finds its program in the volume mixer", () => {
  const apps = ['chrome', 'msedge', 'firefox', 'Spotify', 'vlc', 'Discord'].map((name) => ({ name }));
  assert.strictEqual(p.appOf('Chrome', apps), 'chrome');
  assert.strictEqual(p.appOf('MSEdge', apps), 'msedge');
  assert.strictEqual(p.appOf('308046B0AF4A39CB', apps), 'firefox');
  assert.strictEqual(p.appOf('SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify', apps), 'Spotify');
  assert.strictEqual(p.appOf('C:\\Program Files\\VideoLAN\\VLC\\vlc.exe', apps), 'vlc');
  assert.strictEqual(p.appOf('SomethingElse', apps), null);
  assert.strictEqual(p.appOf('6F940AC27A98DD61', [{ name: 'Discord' }, { name: 'waterfox' }]), 'waterfox');
  assert.strictEqual(p.appOf(null, apps), null);
  const helium = [{ name: 'chrome', label: 'Helium' }, { name: 'Discord', label: null }];
  assert.strictEqual(p.appOf('Helium.G5SWQASBOORR632UUITYUWLJ5A', helium), 'chrome');
});

test('a YouTube request can only ever open youtube.com', () => {
  assert.strictEqual(p.youtubeUrl({ t: 'youtube', q: ' lo fi & chill ' }), 'https://www.youtube.com/results?search_query=lo%20fi%20%26%20chill');
  assert.strictEqual(p.youtubeUrl({ t: 'youtube', q: '' }), 'https://www.youtube.com/');
  for (const bad of [null, {}, { t: 'youtube' }, { t: 'youtube', q: 5 }, { t: 'youtube', q: 'x'.repeat(201) }]) assert.strictEqual(p.youtubeUrl(bad), null);
});

test('the helper is only asked while a phone watches', () => {
  const lines = [];
  const heard = [];
  const media = createMedia((l) => lines.push(l), 60000);
  media.onInfo((i) => heard.push(i));
  const answer = 'NP ' + JSON.stringify({ current: 'Chrome', sessions: [], apps: [{ name: 'chrome', volume: 50, muted: false }] });
  media.reply(answer);
  assert.strictEqual(heard.length, 0);
  media.watch();
  media.send('T toggle -');
  media.reply(answer);
  media.reply('NP {broken');
  media.stop();
  assert.deepStrictEqual(lines, ['Q', 'T toggle -', 'Q']);
  assert.strictEqual(heard.length, 1);
  assert.strictEqual(heard[0].app, 'chrome');
  assert.strictEqual(parse('something else'), null);
});
