// A small meeting place for BLE Remote, to run on your own server. It lets a phone and the
// people it invited find each other from anywhere. Everything between them is locked with a
// key that only the link holds, so this server passes on what it cannot read. It keeps
// nothing on disk and writes no log of who talks.
//
//   node relay.mjs            needs Node 20 or newer and nothing else
//
// Settings are environment variables, all optional; see README.md in this folder.
import { createServer } from 'node:http';
import { createServer as createSecureServer } from 'node:https';
import { createSocket } from 'node:dgram';
import { createHash, createHmac, timingSafeEqual } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const FONTS = ['regular', 'medium', 'semibold', 'bold'].map(w => `jakarta-${w}.woff2`);
const CSP = "default-src 'none'; style-src 'unsafe-inline'; script-src 'self'; connect-src 'self'; font-src 'self'; form-action 'none'; base-uri 'none'; frame-ancestors 'none'";
const ROOM = /^[A-Za-z0-9_-]{22}$/;
const MAX_ASK = 160 * 1024;     // one locked request
const MAX_REPLY = 1024 * 1024;  // one locked answer, only from the phone
const MAX_BATCH = 512 * 1024;   // what the phone gets at once
const MAX_VISITORS = 20_000;

const sha = text => createHash('sha256').update(text).digest();
const same = (a, b) => timingSafeEqual(sha(a), sha(b));

export function createRelay(options = {}) {
  const o = {
    password: '', maxRooms: 500, pollMs: 25_000, askMs: 20_000, onlineMs: 45_000, forgetMs: 30 * 86_400_000,
    burst: 80, perSecond: 25, waiting: 15, trustProxy: false, stunPort: 0, turnUrl: '', turnUser: '', turnPass: '', turnSecret: '', publicHost: '',
    pageDir: [join(HERE, 'page'), join(HERE, '../core/src/main/resources/lan')].find(existsSync), ...options,
  };
  // The same page as on the same Wi-Fi; it only has to know that everything goes through a server.
  const page = o.pageDir ? Buffer.from(readFileSync(join(o.pageDir, 'index.html'), 'utf8').replace('<html ', '<html data-relay ')) : null;
  const scripts = new Map(o.pageDir ? ['words.js', 'app.js', 'call.js'].map(f => ['/' + f, readFileSync(join(o.pageDir, f))]) : []);
  const fonts = new Map(o.pageDir ? FONTS.map(f => ['/' + f, readFileSync(join(o.pageDir, f))]) : []);
  const rooms = new Map();   // id -> { owner, seen, asks: [], waiting: Map(id -> answer), poll }
  const visitors = new Map(); // address -> { left, at, wrong, until }
  let nextAsk = 1;

  function visitor(req) {
    const forwarded = o.trustProxy && String(req.headers['x-forwarded-for'] || '').split(',').pop().trim();
    const address = network(forwarded || req.socket.remoteAddress || '?');
    const now = Date.now();
    let v = visitors.get(address);
    if (!v) {
      if (visitors.size >= MAX_VISITORS) for (const [old, w] of visitors) if (now > w.until) { visitors.delete(old); break; }
      visitors.set(address, v = { left: o.burst, at: now, wrong: 0, until: 0, waiting: 0 });
    }
    v.left = Math.min(o.burst, v.left + (now - v.at) / 1000 * o.perSecond);
    v.at = now;
    return v;
  }

  function send(res, status, body, headers = {}) {
    if (res.writableEnded || res.destroyed) return;
    const data = Buffer.isBuffer(body) ? body : Buffer.from(JSON.stringify(body));
    res.writeHead(status, {
      'Content-Type': 'application/json', 'Content-Length': data.length, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff',
      'Referrer-Policy': 'no-referrer', 'X-Frame-Options': 'DENY', 'Content-Security-Policy': CSP, ...headers,
    });
    res.end(data);
  }
  const problem = (res, status, error) => send(res, status, { error });

  async function read(req, most) {
    const parts = []; let size = 0;
    for await (const part of req) {
      size += part.length;
      // Read a little further without keeping it, so that the sender hears why.
      if (size > 4 * most) break;
      if (size <= most) parts.push(part);
    }
    if (size > most) throw Object.assign(new Error('Too long'), { status: 413 });
    try { return JSON.parse(Buffer.concat(parts).toString('utf8') || '{}') || {}; } catch { throw Object.assign(new Error('Bad request'), { status: 400 }); }
  }

  const online = room => room && !room.closed && (room.poll || Date.now() - room.seen < o.onlineMs);

  /** Hands everything that waits to the phone, if it is listening. */
  function deliver(room) {
    if (!room.poll || !room.asks.length) return;
    const { res, timer } = room.poll;
    clearTimeout(timer);
    room.poll = null; room.seen = Date.now();
    let size = 0, count = 0;
    for (const a of room.asks) { if (count && size + a.data.length > MAX_BATCH) break; size += a.data.length; count++; }
    send(res, 200, { asks: room.asks.splice(0, count) });
  }

  function endPoll(room) {
    if (!room.poll) return;
    clearTimeout(room.poll.timer);
    send(room.poll.res, 200, { asks: [] });
    room.poll = null; room.seen = Date.now();
  }

  /** For the phone's own calls: open, poll, reply, close, and ice, which it passes on to those who gave the PIN. */
  async function host(action, id, req, res, v) {
    const owner = String(req.headers['x-host'] || '');
    if (owner.length < 20 || owner.length > 200) return problem(res, 400, 'Bad request');
    let room = rooms.get(id);
    if (action === 'open') {
      if (o.password) {
        if (Date.now() < v.until) return problem(res, 429, 'Too many tries');
        if (!same(String(req.headers['x-password'] || ''), o.password)) {
          if (++v.wrong >= 10) { v.wrong = 0; v.until = Date.now() + 10 * 60_000; }
          return problem(res, 401, 'Wrong password');
        }
      }
      if (room && !timingSafeEqual(room.owner, sha(owner))) return problem(res, 403, 'This room belongs to another phone');
      if (!room) {
        if (rooms.size >= o.maxRooms) {
          const idle = [...rooms].filter(([, r]) => !online(r)).sort((a, b) => a[1].seen - b[1].seen)[0];
          if (!idle) return problem(res, 503, 'The server is full');
          rooms.delete(idle[0]);
        }
        rooms.set(id, room = { owner: sha(owner), seen: 0, asks: [], waiting: new Map(), poll: null, closed: false });
      }
      room.closed = false; room.seen = Date.now();
      return send(res, 200, {});
    }
    if (!room || !timingSafeEqual(room.owner, sha(owner))) return problem(res, 404, 'No such room');
    room.seen = Date.now();
    if (req.method === 'GET') return send(res, 200, { iceServers: ice(req) });
    const body = await read(req, MAX_REPLY);
    if (action === 'poll') {
      // What the phone cannot unlock or was sent again: whoever asked is told, and the place is free.
      for (const n of Array.isArray(body.drop) ? body.drop.slice(0, 100) : []) room.waiting.get(n)?.(400, { error: 'The other phone did not understand that' });
      room.closed = false;
      endPoll(room);
      room.poll = { res, timer: setTimeout(() => endPoll(room), o.pollMs) };
      const mine = room.poll;
      res.on('close', () => { if (room.poll === mine && !res.writableEnded) { clearTimeout(mine.timer); room.poll = null; } });
      return deliver(room);
    }
    if (action === 'reply') {
      room.waiting.get(body.id)?.(200, { data: String(body.data || '') });
      return send(res, 200, {});
    }
    if (action === 'close') {
      room.closed = true;
      for (const answer of room.waiting.values()) answer(503, { error: 'The other phone left' });
      endPoll(room);
      return send(res, 200, {});
    }
    return problem(res, 404, 'Not found');
  }

  /** A guest's request: waits here until the phone has answered it. */
  async function ask(id, req, res, v) {
    const body = await read(req, MAX_ASK);
    const room = rooms.get(id);
    if (typeof body.data !== 'string' || !body.data) return problem(res, 400, 'Bad request');
    if (!online(room)) return problem(res, 503, 'The other phone is not connected');
    if (room.waiting.size >= 60 || v.waiting >= o.waiting) return problem(res, 503, 'Too many requests');
    v.waiting++;
    const n = nextAsk++;
    const finish = (status, answer) => {
      if (!room.waiting.delete(n)) return;
      clearTimeout(timer);
      v.waiting--;
      room.asks = room.asks.filter(a => a.id !== n);
      send(res, status, answer);
    };
    const timer = setTimeout(() => finish(504, { error: 'No answer from the other phone' }), o.askMs);
    room.waiting.set(n, finish);
    res.on('close', () => { if (!res.writableEnded) finish(499, {}); });
    room.asks.push({ id: n, data: body.data });
    deliver(room);
  }

  /** What two sides need to find each other for a call. */
  function ice(req) {
    const servers = [];
    const name = o.publicHost || String(req.headers.host || '').replace(/:\d+$/, '');
    if (o.stunPort && name) servers.push({ urls: `stun:${name}:${o.stunPort}` });
    if (o.turnUrl) {
      if (o.turnSecret) {
        const username = String(Math.floor(Date.now() / 1000) + 6 * 3600);
        servers.push({ urls: o.turnUrl, username, credential: createHmac('sha1', o.turnSecret).update(username).digest('base64') });
      } else servers.push({ urls: o.turnUrl, username: o.turnUser, credential: o.turnPass });
    }
    return servers;
  }

  async function handle(req, res) {
    const path = req.url.split('?')[0];
    if (req.method === 'GET') {
      if (path === '/' && page) return send(res, 200, page, { 'Content-Type': 'text/html; charset=utf-8' });
      if (scripts.has(path)) return send(res, 200, scripts.get(path), { 'Content-Type': 'text/javascript; charset=utf-8' });
      if (fonts.has(path)) return send(res, 200, fonts.get(path), { 'Content-Type': 'font/woff2', 'Cache-Control': 'max-age=86400' });
      if (path === '/info') return send(res, 200, { app: 'ble-remote-relay', version: 1, password: !!o.password, calls: !!o.stunPort, turn: !!o.turnUrl });
    }
    const [, r, id, action, rest] = path.split('/');
    if (r !== 'r' || !ROOM.test(id || '') || rest !== undefined) return problem(res, 404, 'Not found');
    const v = visitor(req);
    if (v.left < 1) return problem(res, 429, 'Too many requests');
    v.left--;
    if (req.method !== 'POST' && !(req.method === 'GET' && action === 'ice')) return problem(res, 405, 'Not allowed');
    if (action === 'ask') return ask(id, req, res, v);
    return host(action, id, req, res, v);
  }

  const cleaning = setInterval(() => {
    const now = Date.now();
    for (const [id, room] of rooms) if (!room.poll && now - room.seen > o.forgetMs) rooms.delete(id);
    for (const [address, v] of visitors) if (now - v.at > 60_000 && now > v.until && !v.waiting && !(v.wrong && now - v.at < 600_000)) visitors.delete(address);
  }, 60_000);
  cleaning.unref();

  const listener = (req, res) => handle(req, res).catch(e => problem(res, e.status || 500, e.status ? e.message : 'Something went wrong'));
  const server = o.tls ? createSecureServer(o.tls, listener) : createServer(listener);
  server.requestTimeout = 30_000;
  server.headersTimeout = 10_000;
  server.on('close', () => clearInterval(cleaning));
  return server;
}

/** Tells a phone which address the internet sees it at (STUN, RFC 8489, binding requests only). */
export function stunAnswer(message, from) {
  if (message.length < 20 || message.readUInt16BE(0) !== 0x0001 || message.readUInt32BE(4) !== 0x2112a442) return null;
  const four = from.family === 'IPv4' || from.family === 4;
  const raw = four ? Buffer.from(from.address.split('.').map(Number)) : ipv6(from.address);
  if (!raw) return null;
  const mask = message.subarray(4, 20);
  const value = Buffer.alloc(4 + raw.length);
  value[1] = four ? 1 : 2;
  value.writeUInt16BE(from.port ^ 0x2112, 2);
  raw.forEach((b, i) => { value[4 + i] = b ^ mask[i]; });
  const head = Buffer.alloc(24);
  head.writeUInt16BE(0x0101, 0);
  head.writeUInt16BE(4 + value.length, 2);
  message.copy(head, 4, 4, 20);
  head.writeUInt16BE(0x0020, 20);
  head.writeUInt16BE(value.length, 22);
  return Buffer.concat([head, value]);
}

/** Who counts as one visitor: an IPv4 address, or the first half of an IPv6 one, as one home has all of the rest. */
export function network(address) {
  const four = /(\d+\.\d+\.\d+\.\d+)$/.exec(address);
  if (four) return four[1];
  return ipv6(address)?.toString('hex', 0, 8) ?? address.slice(0, 60);
}

function ipv6(text) {
  const [a, b] = text.split('%')[0].split('::');
  const left = a ? a.split(':') : [], right = b ? b.split(':') : [];
  const groups = b === undefined ? left : [...left, ...Array(8 - left.length - right.length).fill('0'), ...right];
  if (groups.length !== 8 || groups.some(g => !/^[0-9a-f]{1,4}$/i.test(g))) return null;
  return Buffer.from(groups.flatMap(g => { const n = parseInt(g, 16); return [n >> 8, n & 255]; }));
}

export function startStun(port, host) {
  const sockets = ['udp4', 'udp6'].map(type => {
    const s = createSocket(type === 'udp6' ? { type, ipv6Only: true } : type);
    s.on('message', (m, from) => {
      // Some send from port 0, where no answer can go.
      const a = from.port > 0 && stunAnswer(m, from);
      if (a) try { s.send(a, from.port, from.address, () => {}); } catch {}
    });
    s.on('error', () => s.close());
    s.bind(port, host);
    return s;
  });
  return { sockets, stop: () => sockets.forEach(s => { try { s.close(); } catch {} }) };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const e = process.env;
  const port = Number(e.PORT || 8788);
  const stunPort = e.STUN_PORT === '0' ? 0 : Number(e.STUN_PORT || 3478);
  const tls = e.TLS_CERT && e.TLS_KEY ? { cert: readFileSync(e.TLS_CERT), key: readFileSync(e.TLS_KEY) } : undefined;
  const server = createRelay({
    password: e.PASSWORD || '', trustProxy: e.TRUST_PROXY === '1', stunPort, tls, publicHost: e.PUBLIC_HOST || '',
    turnUrl: e.TURN_URL || '', turnUser: e.TURN_USER || '', turnPass: e.TURN_PASS || '', turnSecret: e.TURN_SECRET || '',
  });
  // Always reachable from outside, also when HOST keeps the page behind a proxy.
  const { stop } = stunPort ? startStun(stunPort) : { stop() {} };
  server.listen(port, e.HOST, () => {
    console.log(`BLE Remote relay on port ${server.address().port}${tls ? ' (https)' : ''}${e.PASSWORD ? '' : ' - no PASSWORD set: anyone who finds this address can use it for their own phone'}`);
  });
  for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => { stop(); server.close(); server.closeAllConnections?.(); });
}
