import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { PassThrough } from 'node:stream';
import { bridge, direct, viaServer } from './mcp-bridge.mjs';

async function phone(t, answer) {
  const server = createServer(async (req, res) => {
    let body = ''; for await (const c of req) body += c;
    const { status, text = '' } = answer(req, body);
    res.writeHead(status).end(text);
  });
  await new Promise(done => server.listen(0, '127.0.0.1', done));
  t.after(() => { server.closeAllConnections(); server.close(); });
  return `http://127.0.0.1:${server.address().port}/mcp`;
}

function talk(pass) {
  const input = new PassThrough(), output = new PassThrough(), lines = [];
  output.on('data', d => lines.push(...d.toString().split('\n').filter(Boolean).map(l => JSON.parse(l))));
  bridge(input, output, pass);
  return { send: o => input.write((typeof o === 'string' ? o : JSON.stringify(o)) + '\n'), lines, until: async n => { for (let i = 0; i < 100 && lines.length < n; i++) await new Promise(r => setTimeout(r, 20)); } };
}

test('messages go through with the key, notifications get no answer', async t => {
  const seen = [];
  const url = await phone(t, (req, body) => {
    const m = JSON.parse(body); seen.push([m.method, req.headers.authorization, req.headers['mcp-method'], req.headers['mcp-name']]);
    return m.id === undefined ? { status: 202 } : { status: 200, text: JSON.stringify({ jsonrpc: '2.0', id: m.id, result: { ok: m.method } }) };
  });
  const c = talk(direct(url, 'KEY'));
  c.send({ jsonrpc: '2.0', id: 1, method: 'initialize', params: {} });
  c.send({ jsonrpc: '2.0', method: 'notifications/initialized' });
  c.send({ jsonrpc: '2.0', id: 'b', method: 'tools/call', params: { name: 'stop', _meta: { 'io.modelcontextprotocol/protocolVersion': '2026-07-28' } } });
  await c.until(2);
  await new Promise(r => setTimeout(r, 60));
  assert.deepEqual(c.lines.map(l => l.id).sort(), [1, 'b']);
  assert.deepEqual(seen.find(s => s[0] === 'initialize'), ['initialize', 'Bearer KEY', undefined, undefined]);
  assert.deepEqual(seen.find(s => s[0] === 'tools/call'), ['tools/call', 'Bearer KEY', 'tools/call', 'stop']);
});

test('trouble comes back as an answer, never as silence', async t => {
  const c = talk(direct(await phone(t, () => ({ status: 401, text: '{}' })), 'WRONG'));
  c.send('not json');
  c.send({ jsonrpc: '2.0', id: 7, method: 'tools/list' });
  await c.until(2);
  assert.equal(c.lines.find(l => l.id === null).error.code, -32700);
  assert.match(c.lines.find(l => l.id === 7).error.message, /key is not right/);
  const off = talk(direct(await phone(t, () => ({ status: 404, text: '{"error":"Not switched on"}' })), 'KEY'));
  off.send({ jsonrpc: '2.0', id: 3, method: 'tools/list' });
  await off.until(1);
  assert.equal(off.lines[0].id, 3);
  assert.match(off.lines[0].error.message, /Not switched on/);
  const gone = talk(direct('http://127.0.0.1:9/mcp', 'KEY'));
  gone.send({ jsonrpc: '2.0', id: 1, method: 'tools/list' });
  await gone.until(1);
  assert.match(gone.lines[0].error.message, /cannot be reached/);
});

test('a link has to be complete', () => {
  assert.throws(() => viaServer('https://remote.example.com/#short', 'KEY'));
  assert.throws(() => viaServer('remote.example.com', 'KEY'));
  viaServer('https://remote.example.com/#' + 'a'.repeat(43), 'KEY');
});
