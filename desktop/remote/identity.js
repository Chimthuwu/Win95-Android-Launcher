// Device keys for Win95 Anywhere (ECDSA P-256). The same strings are signed in cloud/worker.js and
// the phone's Anywhere.kt. Keys and signatures travel as base64: SPKI, and the raw 64-byte r||s.
const crypto = require('crypto');

const PREFIX = 'w95a1';
const message = (parts) => Buffer.from([PREFIX, ...parts].join('\n'), 'utf8');
const sha256 = (data) => crypto.createHash('sha256').update(data).digest('hex');

/** A device's id is the hash of its public key. */
const idOf = (publicKey) => sha256(Buffer.from(publicKey, 'base64'));

function newKeys() {
  const { publicKey, privateKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  return {
    publicKey: publicKey.export({ type: 'spki', format: 'der' }).toString('base64'),
    privateKey: privateKey.export({ type: 'pkcs8', format: 'der' }).toString('base64'),
  };
}

function sign(privateKey, parts) {
  const key = crypto.createPrivateKey({ key: Buffer.from(privateKey, 'base64'), type: 'pkcs8', format: 'der' });
  return crypto.sign('sha256', message(parts), { key, dsaEncoding: 'ieee-p1363' }).toString('base64');
}

function verify(publicKey, signature, parts) {
  try {
    const key = crypto.createPublicKey({ key: Buffer.from(publicKey, 'base64'), type: 'spki', format: 'der' });
    if (key.asymmetricKeyType !== 'ec' || key.asymmetricKeyDetails.namedCurve !== 'prime256v1') return false;
    return crypto.verify('sha256', message(parts), { key, dsaEncoding: 'ieee-p1363' }, Buffer.from(signature, 'base64'));
  } catch {
    return false;
  }
}

module.exports = { newKeys, sign, verify, idOf, sha256 };
