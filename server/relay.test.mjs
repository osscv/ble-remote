import test from 'node:test';
import assert from 'node:assert/strict';
import { createRelay, network, stunAnswer, startStun } from './relay.mjs';
import { createSocket } from 'node:dgram';

const ROOM = 'A'.repeat(22), OWNER = 'h'.repeat(32);

async function start(t, options) {
  const server = createRelay({ pollMs: 300, askMs: 400, onlineMs: 300, burst: 500, perSecond: 500, ...options });
  await new Promise(done => server.listen(0, '127.0.0.1', done));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}`;
  return async (path, body, headers = {}) => {
    const r = await fetch(base + path, { method: body ? 'POST' : 'GET', body: body && JSON.stringify(body), headers });
    const text = await r.text();
    let json; try { json = JSON.parse(text); } catch {}
    return { status: r.status, json, text, headers: r.headers };
  };
}
const own = { 'X-Host': OWNER };

test('a request reaches the phone and its answer comes back', async t => {
  const call = await start(t);
  assert.equal((await call(`/r/${ROOM}/ask`, { data: 'x' })).status, 503);
  assert.equal((await call(`/r/${ROOM}/open`, {}, own)).status, 200);
  const polled = call(`/r/${ROOM}/poll`, {}, own);
  const asked = call(`/r/${ROOM}/ask`, { data: 'locked' });
  const { asks } = (await polled).json;
  assert.equal(asks[0].data, 'locked');
  await call(`/r/${ROOM}/reply`, { id: asks[0].id, data: 'answer' }, own);
  assert.deepEqual((await asked).json, { data: 'answer' });
});

test('requests wait while the phone is between two polls, and polls end by themselves', async t => {
  const call = await start(t);
  await call(`/r/${ROOM}/open`, {}, own);
  const asked = call(`/r/${ROOM}/ask`, { data: 'a' });
  await new Promise(r => setTimeout(r, 30));
  const { asks } = (await call(`/r/${ROOM}/poll`, {}, own)).json;
  await call(`/r/${ROOM}/reply`, { id: asks[0].id, data: 'b' }, own);
  assert.equal((await asked).json.data, 'b');
  assert.deepEqual((await call(`/r/${ROOM}/poll`, {}, own)).json, { asks: [] });
});

test('only the phone that opened a room can answer for it', async t => {
  const call = await start(t);
  await call(`/r/${ROOM}/open`, {}, own);
  const other = { 'X-Host': 'z'.repeat(32) };
  assert.equal((await call(`/r/${ROOM}/open`, {}, other)).status, 403);
  assert.equal((await call(`/r/${ROOM}/poll`, {}, other)).status, 404);
  assert.equal((await call(`/r/${ROOM}/reply`, { id: 1, data: 'x' }, other)).status, 404);
  assert.equal((await call(`/r/${ROOM}/open`, {})).status, 400);
});

test('nobody waits for ever', async t => {
  const call = await start(t);
  await call(`/r/${ROOM}/open`, {}, own);
  assert.equal((await call(`/r/${ROOM}/ask`, { data: 'a' })).status, 504);
  await new Promise(r => setTimeout(r, 350));
  assert.equal((await call(`/r/${ROOM}/ask`, { data: 'a' })).status, 503);
  await call(`/r/${ROOM}/open`, {}, own);
  const asked = call(`/r/${ROOM}/ask`, { data: 'a' });
  await new Promise(r => setTimeout(r, 30));
  await call(`/r/${ROOM}/close`, {}, own);
  assert.equal((await asked).status, 503);
});

test('a password keeps strangers from opening rooms', async t => {
  const call = await start(t, { password: 'secret' });
  assert.equal((await call(`/r/${ROOM}/open`, {}, own)).status, 401);
  assert.equal((await call(`/r/${ROOM}/open`, {}, { ...own, 'X-Password': 'secret' })).status, 200);
  for (let i = 0; i < 9; i++) await call(`/r/${ROOM}/open`, {}, { ...own, 'X-Password': 'guess' });
  assert.equal((await call(`/r/${ROOM}/open`, {}, { ...own, 'X-Password': 'secret' })).status, 429);
  assert.equal((await call('/info')).json.password, true);
});

test('too much is refused', async t => {
  const call = await start(t, { burst: 5, perSecond: 0 });
  assert.equal((await call(`/r/${ROOM}/ask`, { data: 'x'.repeat(300_000) })).status, 413);
  for (let i = 0; i < 4; i++) await call(`/r/${ROOM}/ask`, { data: 'x' });
  assert.equal((await call(`/r/${ROOM}/ask`, { data: 'x' })).status, 429);
  assert.equal((await call('/')).status, 200);
});

test('the server makes room for a new phone by forgetting one that is away', async t => {
  const call = await start(t, { maxRooms: 1 });
  await call(`/r/${ROOM}/open`, {}, own);
  assert.equal((await call(`/r/${'B'.repeat(22)}/open`, {}, own)).status, 503);
  await new Promise(r => setTimeout(r, 350));
  assert.equal((await call(`/r/${'B'.repeat(22)}/open`, {}, own)).status, 200);
});

test('serves the page with a strict policy, and nothing else', async t => {
  const call = await start(t);
  const page = await call('/');
  assert.match(page.text, /<!doctype html>/i);
  assert.match(page.headers.get('content-security-policy'), /default-src 'none'/);
  assert.equal((await call('/jakarta-bold.woff2')).status, 200);
  for (const p of ['/../relay.mjs', '/relay.mjs', '/r/short/ask', `/r/${ROOM}/ask/more`, '/r']) assert.equal((await call(p)).status, 404, p);
});

test('junk is dropped by the phone and gives its place back', async t => {
  const call = await start(t, { askMs: 5_000, waiting: 3 });
  await call(`/r/${ROOM}/open`, {}, own);
  const junk = [1, 2, 3].map(() => call(`/r/${ROOM}/ask`, { data: 'junk' }));
  await new Promise(r => setTimeout(r, 50));
  assert.equal((await call(`/r/${ROOM}/ask`, { data: 'x' })).status, 503, 'one visitor cannot take all the places');
  const { asks } = (await call(`/r/${ROOM}/poll`, {}, own)).json;
  const polled = call(`/r/${ROOM}/poll`, { drop: asks.map(a => a.id) }, own);
  assert.deepEqual((await Promise.all(junk)).map(r => r.status), [400, 400, 400]);
  const asked = call(`/r/${ROOM}/ask`, { data: 'real' });
  const [real] = (await polled).json.asks;
  assert.equal(real.data, 'real');
  await call(`/r/${ROOM}/reply`, { id: real.id, data: 'x'.repeat(400_000) }, own);
  assert.equal((await asked).json.data.length, 400_000);
});

test('the phone never gets more at once than it takes', async t => {
  const call = await start(t, { askMs: 3_000 });
  await call(`/r/${ROOM}/open`, {}, own);
  const big = [1, 2, 3, 4, 5].map(() => call(`/r/${ROOM}/ask`, { data: 'x'.repeat(150_000) }));
  await new Promise(r => setTimeout(r, 200));
  let got = 0;
  while (got < 5) {
    const r = await call(`/r/${ROOM}/poll`, {}, own);
    assert.ok(r.text.length < 600_000);
    got += r.json.asks.length;
    for (const a of r.json.asks) await call(`/r/${ROOM}/reply`, { id: a.id, data: 'ok' }, own);
  }
  assert.ok((await Promise.all(big)).every(r => r.status === 200));
});

test('one home counts as one visitor', () => {
  assert.equal(network('::ffff:192.0.2.7'), '192.0.2.7');
  assert.equal(network('2001:db8:1:2::1'), network('2001:db8:1:2:ffff:1:2:3'));
  assert.notEqual(network('2001:db8:1:2::1'), network('2001:db8:1:3::1'));
  assert.equal(network('?'), '?');
});

test('call helpers are only for the phone, which passes them on', async t => {
  const call = await start(t, { stunPort: 3478, turnUrl: 'turn:turn.example:3478', turnSecret: 's' });
  assert.equal((await call(`/r/${ROOM}/ice`)).status, 400);
  await call(`/r/${ROOM}/open`, {}, own);
  assert.equal((await call(`/r/${ROOM}/ice`)).status, 400);
  assert.equal((await call(`/r/${ROOM}/ice`, null, { 'X-Host': 'z'.repeat(32) })).status, 404);
  const { iceServers } = (await call(`/r/${ROOM}/ice`, null, own)).json;
  assert.equal(iceServers[0].urls, 'stun:127.0.0.1:3478');
  assert.match(iceServers[1].username, /^\d+$/);
  assert.equal(Buffer.from(iceServers[1].credential, 'base64').length, 20);
});

test('STUN tells a phone its own address', async t => {
  const request = Buffer.alloc(20);
  request.writeUInt16BE(1, 0); request.writeUInt32BE(0x2112a442, 4); request.fill(7, 8);
  const a = stunAnswer(request, { address: '192.0.2.1', port: 32853, family: 'IPv4' });
  assert.equal(a.readUInt16BE(26) ^ 0x2112, 32853);
  assert.deepEqual([...a.subarray(28)].map((b, i) => b ^ request[4 + i]), [192, 0, 2, 1]);
  const six = stunAnswer(request, { address: '2001:db8::1', port: 1, family: 'IPv6' });
  assert.deepEqual([...six.subarray(28)].map((b, i) => b ^ request[4 + i]).map(b => b.toString(16).padStart(2, '0')).join(''), '20010db8000000000000000000000001');
  assert.equal(stunAnswer(Buffer.from('hello'), {}), null);

  const { stop, sockets } = startStun(39478, '127.0.0.1'); t.after(stop);
  // A packet that says it comes from port 0 cannot be answered, and must not end the server.
  sockets[0].emit('message', request, { address: '127.0.0.1', port: 0, family: 'IPv4' });
  const s = createSocket('udp4'); t.after(() => s.close());
  const answered = new Promise(done => s.once('message', done));
  await new Promise(r => setTimeout(r, 50));
  s.send(request, 39478, '127.0.0.1');
  assert.equal((await answered).readUInt16BE(26) ^ 0x2112, s.address().port);
});
