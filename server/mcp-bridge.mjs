#!/usr/bin/env node
/*
 * Lets an AI program that only starts local MCP servers control the app: it speaks MCP on standard
 * input and output, one message per line, and passes everything on to the phone.
 *
 *   node mcp-bridge.mjs --url http://192.168.1.23:8787/mcp --token KEY        on the same Wi-Fi
 *   node mcp-bridge.mjs --link 'https://remote.example.com/#...' --token KEY  from anywhere
 *
 * Address, link and key are in the app: Play together > Another AI. They can also come from the
 * environment: BLE_REMOTE_URL, BLE_REMOTE_LINK, BLE_REMOTE_TOKEN. No dependencies; Node 20 or newer.
 */
import { createCipheriv, createDecipheriv, createHash, randomBytes } from 'node:crypto';
import { createInterface } from 'node:readline';
import { pathToFileURL } from 'node:url';

/** Locked on this side, unlocked on the phone: the server in between passes on what it cannot read. */
export function viaServer(link, token) {
  const m = /^(https?:\/\/[^#\s]+?)\/?#([\w-]{43})$/.exec(link.trim());
  if (!m) throw new Error('That link is not complete');
  const key = Buffer.from(m[2], 'base64url'), room = createHash('sha256').update('room|' + m[2]).digest().subarray(0, 16).toString('base64url');
  const me = randomBytes(12).toString('base64url');
  let n = 0, word = '';
  const once = async body => {
    const count = ++n, iv = randomBytes(12), cipher = createCipheriv('aes-256-gcm', key, iv);
    cipher.setAAD(Buffer.from('ask|' + room));
    const plain = JSON.stringify({ c: me, n: count, m: 'POST', p: '/mcp', t: token, b: body, e: word });
    const data = Buffer.concat([iv, cipher.update(plain, 'utf8'), cipher.final(), cipher.getAuthTag()]).toString('base64url');
    const res = await fetch(`${m[1]}/r/${room}/ask`, { method: 'POST', body: JSON.stringify({ data }), signal: AbortSignal.timeout(30_000) });
    const answer = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(answer.error || `The server answered ${res.status}`);
    const raw = Buffer.from(answer.data, 'base64url'), open = createDecipheriv('aes-256-gcm', key, raw.subarray(0, 12));
    open.setAAD(Buffer.from(`reply|${room}|${me}|${count}`)); open.setAuthTag(raw.subarray(-16));
    const reply = JSON.parse(Buffer.concat([open.update(raw.subarray(12, -16)), open.final()]).toString('utf8'));
    word = reply.e || '';
    return { status: reply.s, body: reply.b };
  };
  // The phone changes its word every minute. With an old one nothing was done, and the answer holds the new one.
  return async body => { const first = await once(body); return first.status === 428 ? once(body) : first; };
}

export function direct(url, token) {
  return async (body, message) => {
    const headers = { 'Content-Type': 'application/json', Accept: 'application/json, text/event-stream', Authorization: `Bearer ${token}` };
    // Newer programs say on every message which version they speak; over HTTP that also goes in the headers.
    const version = message?.params?._meta?.['io.modelcontextprotocol/protocolVersion'];
    if (version) {
      headers['MCP-Protocol-Version'] = version;
      headers['Mcp-Method'] = message.method;
      if (message.method === 'tools/call') headers['Mcp-Name'] = String(message.params?.name ?? '');
    }
    const res = await fetch(url, { method: 'POST', headers, body, signal: AbortSignal.timeout(30_000) });
    return { status: res.status, body: await res.text() };
  };
}

export function bridge(input, output, pass, log = () => {}) {
  const say = o => output.write(JSON.stringify(o) + '\n');
  createInterface({ input, crlfDelay: Infinity }).on('line', async line => {
    if (!line.trim()) return;
    let message;
    try { message = JSON.parse(line); } catch { return say({ jsonrpc: '2.0', id: null, error: { code: -32700, message: 'Not JSON' } }); }
    const id = message?.id;
    try {
      const { status, body } = await pass(line, message);
      if (status === 401) throw new Error('The key is not right. Copy it again from the app.');
      if (!body.trim() || id === undefined && !Array.isArray(message)) return;
      let answer;
      try { answer = JSON.parse(body); } catch { throw new Error(`Something else answered (${status})`); }
      if (!Array.isArray(answer) && answer?.jsonrpc !== '2.0') throw new Error(answer?.error || `Status ${status}`);
      say(answer);
    } catch (e) {
      log(e.message);
      if (id !== undefined) say({ jsonrpc: '2.0', id, error: { code: -32000, message: `The phone cannot be reached: ${e.message}` } });
    }
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const option = name => { const i = process.argv.indexOf('--' + name); return i > 0 ? process.argv[i + 1] : process.env['BLE_REMOTE_' + name.toUpperCase()]; };
  const url = option('url'), link = option('link'), token = option('token');
  if (!token || !url === !link) {
    console.error('Use: node mcp-bridge.mjs (--url ADDRESS | --link LINK) --token KEY');
    process.exit(2);
  }
  try { bridge(process.stdin, process.stdout, link ? viaServer(link, token) : direct(url, token), text => console.error(text)); }
  catch (e) { console.error(e.message); process.exit(2); }
}
