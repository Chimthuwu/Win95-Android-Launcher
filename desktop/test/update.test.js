const test = require('node:test');
const assert = require('node:assert');
const { EventEmitter } = require('node:events');
const { startUpdates, updateText } = require('../update');

function start() {
  const updater = new EventEmitter();
  updater.checkForUpdates = () => Promise.resolve();
  updater.quitAndInstall = (...a) => { updater.installed = a; };
  const seen = [];
  const restart = startUpdates((s) => seen.push(s), updater);
  return { updater, seen, restart };
}

test('a download is shown from its start to the end', () => {
  const { updater, seen, restart } = start();
  updater.emit('update-available', { version: '9.9.9' });
  updater.emit('download-progress', { transferred: 50, total: 200 });
  updater.emit('update-downloaded', { version: '9.9.9' });
  assert.deepEqual(seen.map(updateText), ['Downloading version 9.9.9: starting…', 'Downloading version 9.9.9: 25%', '']);
  assert.deepEqual(seen[2], { state: 'ready', version: '9.9.9' });
  restart();
  assert.deepEqual(updater.installed, [false, true]);
});

test('a later check does not take away an update that is ready', () => {
  const { updater, seen } = start();
  updater.emit('update-available', { version: '9.9.9' });
  updater.emit('update-downloaded', { version: '9.9.9' });
  updater.emit('update-available', { version: '9.9.9' });
  updater.emit('error', new Error('offline'));
  assert.equal(seen.at(-1).state, 'ready');
  updater.emit('update-available', { version: '9.9.10' });
  assert.equal(seen.at(-1).state, 'downloading');
});

test('a broken download says so; a check that fails is silent', () => {
  const { updater, seen } = start();
  updater.emit('error', new Error('offline'));
  assert.equal(seen.length, 0);
  updater.emit('update-available', { version: '9.9.9' });
  updater.emit('error', new Error('checksum'));
  assert.equal(updateText(seen.at(-1)), 'Version 9.9.9 could not be downloaded');
});
