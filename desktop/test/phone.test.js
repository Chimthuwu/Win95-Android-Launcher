const test = require('node:test');
const assert = require('node:assert');
const { homeAddress, newQr, parseDevices, parseServices, scannedBy } = require('../phone');

test('only home-network addresses reach adb', () => {
  for (const ok of ['192.168.1.23:37000', '10.0.0.5:5555', '172.20.1.2:40000', '100.101.1.2:5555']) {
    assert.strictEqual(homeAddress(` ${ok} `), ok);
  }
  for (const bad of ['8.8.8.8:5555', '172.32.0.1:5555', '192.168.1.23', '192.168.1.300:5555', '192.168.1.2:70000',
    'phone.local:5555', '-a', '192.168.1.2:5555 extra', '', null]) {
    assert.strictEqual(homeAddress(bad), '', String(bad));
  }
});

test('a cabled phone comes before a wireless one', () => {
  const out = 'List of devices attached\r\n192.168.1.5:41234\tdevice\r\nR58M123\tunauthorized\r\n\r\n';
  assert.deepStrictEqual(parseDevices(out).map((d) => [d.serial, d.state]),
    [['R58M123', 'unauthorized'], ['192.168.1.5:41234', 'device']]);
});

test('finds phones announcing Wireless debugging, not ones waiting to pair', () => {
  const out = 'List of discovered mdns services\n' +
    'adb-ABC-x\t_adb-tls-pairing._tcp\t192.168.1.5:33333\n' +
    'adb-ABC-x\t_adb-tls-connect._tcp\t192.168.1.5:41234\n';
  assert.deepStrictEqual(parseServices(out), ['192.168.1.5:41234']);
  assert.deepStrictEqual(parseServices(out, 'pairing'), ['192.168.1.5:33333']);
});

test('a QR code is in the form Android reads, and never the same twice', () => {
  const qr = newQr();
  assert.match(qr.text, /^WIFI:T:ADB;S:win95-\w{10};P:\w{12};;$/);
  assert.notStrictEqual(newQr().secret, qr.secret);
});

test('only the phone that scanned this QR code is paired', () => {
  const out = 'List of discovered mdns services\n' +
    'win95-other\t_adb-tls-pairing._tcp\t192.168.1.9:1111\n' +
    'win95-mine\t_adb-tls-connect._tcp\t192.168.1.5:2222\n' +
    'win95-mine\t_adb-tls-pairing._tcp\t192.168.1.5:3333\n';
  assert.strictEqual(scannedBy(out, 'win95-mine'), '192.168.1.5:3333');
  assert.strictEqual(scannedBy(out, 'win95-min'), '');
});
