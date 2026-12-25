'use strict';
const $ = id => document.getElementById(id);
const HUES = { 'Gentle': 'mint', 'Build-up': 'blue', 'Rhythm': 'lilac', 'Intense': 'rose', 'Surprise': 'amber', '轻柔': 'mint', '渐强': 'blue', '节奏': 'lilac', '强劲': 'rose', '惊喜': 'amber' };
const RELAY = 'relay' in document.documentElement.dataset;
let last = null, token = null, timer = 0, dragging = false, lastSent = 0, pending = null, names = '', items = [], group = '';
const keep = {
  get(k) { try { return sessionStorage.getItem(k); } catch (e) { return null; } },
  set(k, v) { try { if (v === null) sessionStorage.removeItem(k); else sessionStorage.setItem(k, v); } catch (e) {} },
};

/*
 * Through a server: the link carries a key after the "#", which browsers never send. Everything is
 * locked with it here and unlocked on the other phone, so the server passes on what it cannot read.
 */
const locked = {
  key: null, room: '', n: 0, id: '', word: '',
  b64: bytes => btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''),
  raw: text => Uint8Array.from(atob(text.replace(/-/g, '+').replace(/_/g, '/')), c => c.charCodeAt(0)),
  utf: text => new TextEncoder().encode(text),
  async open(link) {
    this.key = await crypto.subtle.importKey('raw', this.raw(link), 'AES-GCM', false, ['encrypt', 'decrypt']);
    this.room = this.b64((await crypto.subtle.digest('SHA-256', this.utf('room|' + link))).slice(0, 16));
    this.id = this.b64(crypto.getRandomValues(new Uint8Array(12))); this.n = 0;
  },
  // The phone changes its word every minute. With an old one nothing was done, and the answer holds the new one.
  async ask(method, path, body) {
    const first = await this.once(method, path, body);
    return first.status === 428 ? this.once(method, path, body) : first;
  },
  async once(method, path, body) {
    const n = ++this.n, iv = crypto.getRandomValues(new Uint8Array(12));
    const plain = JSON.stringify({ c: this.id, n, m: method, p: path, t: token, b: body, e: this.word });
    const sealed = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: this.utf('ask|' + this.room) }, this.key, this.utf(plain)));
    const all = new Uint8Array(12 + sealed.length); all.set(iv); all.set(sealed, 12);
    let text = ''; for (let i = 0; i < all.length; i += 8192) text += String.fromCharCode(...all.subarray(i, i + 8192));
    const res = await fetch('r/' + this.room + '/ask', { method: 'POST', body: JSON.stringify({ data: btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '') }), cache: 'no-store' });
    const answer = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(answer.error || tr('The server does not answer'));
    const back = this.raw(answer.data);
    const open = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: back.subarray(0, 12), additionalData: this.utf('reply|' + this.room + '|' + this.id + '|' + n) }, this.key, back.subarray(12));
    const reply = JSON.parse(new TextDecoder().decode(open));
    this.word = reply.e || '';
    return { status: reply.s, data: reply.b ? JSON.parse(reply.b) : {} };
  },
};

async function direct(method, path, body) {
  const headers = token ? { 'X-Token': token } : {};
  const res = await fetch(path.slice(1), { method, headers, body: method === 'POST' ? body : undefined, cache: 'no-store' });
  return { status: res.status, data: await res.json().catch(() => ({})) };
}

async function api(path, body) {
  const method = body ? 'POST' : 'GET', text = body ? JSON.stringify(body) : '';
  const { status, data } = RELAY ? await locked.ask(method, '/api/' + path, text) : await direct(method, '/api/' + path, text);
  if (status === 401) { leave(tr('Enter the PIN again.')); throw new Error(data.error); }
  if (status >= 300) throw new Error(data.error || tr('That did not work'));
  return data;
}

function leave(message) {
  token = null; clearTimeout(timer);
  keep.set('t', null);
  if (call) call.end('', true);
  feel(0); $('chat').close(); heard = 0; read = 0; $('log').replaceChildren();
  $('join').hidden = false; $('remote').hidden = true;
  $('join-error').textContent = message || '';
}

async function enter() {
  $('join').hidden = true; $('remote').hidden = false;
  names = '';
  try { render(await api('state')); items = await api('items'); showGroups(); } catch (e) { if (token) fail(e); }
  tick();
}

function button(text, onClick) {
  const b = document.createElement('button');
  b.type = 'button'; b.textContent = text;
  b.addEventListener('click', onClick);
  return b;
}

function showGroups() {
  const all = ['', ...new Set(items.map(i => i.group))];
  if (!all.includes(group)) group = '';
  $('groups').replaceChildren(...all.map(g => {
    const b = button(g || tr('All'), () => { group = g; for (const o of $('groups').children) o.setAttribute('aria-pressed', String(o === b)); showItems(); });
    b.setAttribute('aria-pressed', String(g === group));
    return b;
  }));
  showItems();
}

function showItems() {
  $('items').replaceChildren(...items.filter(i => !group || i.group === group).map(item => {
    const b = $('card').content.firstElementChild.cloneNode(true);
    b.querySelector('.picture').style.setProperty('--hue', 'var(--' + (HUES[item.group] || 'sand') + ')');
    if (item.wave) {
      b.querySelector('.line').setAttribute('d', item.wave);
      b.querySelector('.area').setAttribute('d', item.wave + 'V72H0Z');
    }
    b.querySelector('strong').textContent = item.title;
    b.querySelector('.about').textContent = item.description || '';
    b.querySelector('.meta').textContent = '●'.repeat(item.strength) + '○'.repeat(3 - item.strength) + ' · ' + item.length;
    b.setAttribute('aria-label', tr('Play {0}, {1}', item.title, item.length));
    b.dataset.title = item.title;
    b.addEventListener('click', () => act('play', { id: item.id }));
    return b;
  }));
  if (last) mark(last);
}

/** With turns, a scene can be wished for while someone else has their turn. */
const mayPlay = s => !s.held && s.mode !== 'WATCH' && (s.canControl || s.turns);

function mark(s) {
  for (const b of $('items').children) {
    b.disabled = !mayPlay(s);
    b.classList.toggle('playing', s.kind !== 'idle' && s.title === b.dataset.title);
  }
}

function tick() {
  clearTimeout(timer);
  timer = setTimeout(async () => {
    if (!token) return;
    try { if (!document.hidden) { render(await api('state')); fail(null, true); } } catch (e) { if (token) fail(new Error(tr('Not connected. Trying again…'))); }
    tick();
  }, 1000);
}

let quiet = 0;
function fail(e, onlyConnection) {
  const box = $('error');
  if (e) { box.textContent = e.message; quiet = Date.now(); }
  else if (!onlyConnection || Date.now() - quiet > 3000 || box.textContent === tr('Not connected. Trying again…')) box.textContent = '';
  box.hidden = !box.textContent;
}

async function act(path, body) {
  try { await api(path, body); fail(null); render(await api('state')); } catch (e) { if (token) fail(e); }
}

const KINDS = { running: 'Running', paused: 'Paused', stopping: 'Stopping' };
function render(s) {
  const on = s.kind !== 'idle';
  $('kind').textContent = tr(KINDS[s.kind] || '');
  $('title').textContent = s.title;
  $('detail').textContent = s.detail || (on ? '' : tr('Pick a mode or a scene.'));
  $('clock').textContent = s.clock || '';
  $('clock-label').textContent = s.clockLabel || '';
  $('now').classList.toggle('on', on);
  $('bar').hidden = !on || s.progress == null;
  $('bar').style.setProperty('--p', s.progress || 0);
  $('stop-bar').classList.toggle('on', on);
  $('stop-bar').classList.toggle('beat', s.kind === 'running' || s.kind === 'paused');
  $('stop-label').textContent = tr(s.kind === 'stopping' ? 'Stopping…' : 'STOP');
  last = s;
  $('held').hidden = !s.held;
  $('watch').hidden = s.held || s.mode !== 'WATCH';
  const no = !s.canControl;
  const key = s.maxLevel + '|' + s.names.join('|');
  if (key !== names) {
    names = key;
    $('modes').replaceChildren(...s.names.slice(0, s.maxLevel).map((n, i) => {
      const b = button(n, () => act('level', { level: i + 1 }));
      b.dataset.level = i + 1; b.style.setProperty('--n', i + 1);
      return b;
    }));
    $('level').max = s.maxLevel;
    $('level').style.setProperty('--max', s.maxLevel);
  }
  for (const b of $('modes').children) {
    b.setAttribute('aria-pressed', String(on && Number(b.dataset.level) === s.level));
    b.disabled = no;
  }
  mark(s);
  $('level').disabled = no;
  $('less').disabled = no || !(s.level > 1);
  $('pause').disabled = no || !(s.level > 0);
  $('more').disabled = no || (s.level || 0) >= s.maxLevel;
  if (!dragging) showLevel(s.level || 0);
  showLine(s); showPoints(s, no); showTalk(s);
  $('feel-box').hidden = s.mode !== 'SYNC' || !canFeel;
  feel(s.mode === 'SYNC' && s.kind === 'running' ? s.level || 0 : 0);
}

// --- Taking turns ---

const time = s => Math.floor(s / 60) + ':' + String(s % 60).padStart(2, '0');
function showLine(s) {
  $('turns').hidden = !s.turns;
  if (!s.turns) return;
  const rows = s.line || [], box = $('line');
  while (box.children.length > rows.length) box.lastChild.remove();
  rows.forEach((l, i) => {
    let li = box.children[i];
    if (!li || li.dataset.id !== String(l.id)) {
      const next = document.createElement('li'); next.dataset.id = l.id;
      const who = document.createElement('span'); who.className = 'who'; who.append(l.mine ? tr('{0} (you)', l.name) : l.name, document.createElement('small'));
      const clock = document.createElement('span'); clock.className = 'time';
      next.append(who, clock);
      if (l.mine) next.append(button(tr('End'), () => act('leave', { id: l.id })));
      if (li) li.replaceWith(next); else box.append(next);
      li = next;
    }
    li.classList.toggle('current', l.now);
    li.querySelector('small').textContent = tr(l.now ? 'Now: {0}' : 'Next: {0}', l.what);
    li.querySelector('.time').textContent = l.now ? time(l.seconds) : tr('in {0}', time(l.seconds));
  });
  box.hidden = !rows.length;
  $('turn').hidden = rows.some(l => l.mine) || s.held || s.mode === 'WATCH';
  $('turn').textContent = tr(rows.length ? 'Get in line' : 'Take control');
}
$('turn').addEventListener('click', () => act('turn', {}));

// --- Parts that are controlled one by one ---

let parts = '', touched = 0;
function showPoints(s, no) {
  const list = s.points || [], key = s.maxLevel + '|' + list.map(p => p.name).join('|');
  $('points').hidden = list.length < 2;
  if (key !== parts) {
    parts = key;
    $('points').replaceChildren(...list.map((p, i) => {
      const label = document.createElement('label'), out = document.createElement('output'), input = document.createElement('input');
      input.type = 'range'; input.min = 0; input.max = s.maxLevel; input.step = 1; input.style.setProperty('--max', s.maxLevel);
      input.addEventListener('input', () => { touched = Date.now(); paint(input, out, Number(input.value)); });
      input.addEventListener('change', () => { touched = Date.now(); act('level', { levels: [...$('points').querySelectorAll('input')].map(e => Number(e.value)) }); });
      const line = document.createElement('span'); line.append(p.name + ' ', out);
      label.append(line, input);
      return label;
    }));
  }
  [...$('points').children].forEach((label, i) => {
    const input = label.querySelector('input'); input.disabled = no;
    if (Date.now() - touched > 1500) paint(input, label.querySelector('output'), list[i].level);
  });
}
function paint(input, out, level) {
  const word = level ? last.names[level - 1] : tr('off');
  input.value = level; input.style.setProperty('--value', level); input.setAttribute('aria-valuetext', word); out.textContent = word;
}

// --- Feeling along: this phone vibrates, stronger levels with shorter breaks ---

const canFeel = 'vibrate' in navigator && matchMedia('(pointer: coarse)').matches;
let felt = 0, beat = 0;
function feel(level) {
  if (!$('feel').checked) level = 0;
  if (level === felt) return;
  felt = level; clearInterval(beat);
  if (!canFeel) return;
  if (!level) { navigator.vibrate(0); return; }
  const on = 60 + level * 20, off = Math.max(0, 260 - level * 32), rounds = Math.ceil(2000 / (on + off));
  const pattern = Array.from({ length: rounds }, () => off ? [on, off] : [on]).flat();
  const go = () => navigator.vibrate(off ? pattern : 2000);
  go(); beat = setInterval(go, off ? rounds * (on + off) : 1900);
}
$('feel').addEventListener('change', () => { if (last) feel(last.mode === 'SYNC' && last.kind === 'running' ? last.level || 0 : 0); });
document.addEventListener('visibilitychange', () => { if (document.hidden) feel(0); });

// --- Chat ---

let heard = 0, read = 0, fetching = false;
function showTalk(s) {
  if (s.said > heard && !fetching) load();
  const unread = $('chat').open ? 0 : heard - read;
  $('unread').hidden = !unread; $('unread').textContent = unread > 99 ? '99+' : unread;
  $('chat-open').setAttribute('aria-label', unread ? tr('Chat, {0} new', unread) : tr('Chat'));
  $('call-open').hidden = !('RTCPeerConnection' in window);
  $('call-open').textContent = tr(s.call ? 'Join the call' : 'Call');
}
async function load() {
  fetching = true;
  try {
    const box = $('log'), end = box.scrollHeight - box.scrollTop - box.clientHeight < 60;
    for (const m of await api('messages', { after: heard })) {
      heard = Math.max(heard, m.id);
      const li = document.createElement('li');
      if (m.from === last.you) li.className = 'me';
      else if (m.from === -2) li.className = 'news';
      else { const who = document.createElement('small'); who.textContent = m.name; li.append(who); }
      li.append(m.text); box.append(li);
    }
    if ($('chat').open) read = heard;
    if (end) box.scrollTop = box.scrollHeight;
  } catch (e) { /* The next look at the phone tries again. */ }
  fetching = false;
}
$('chat-open').addEventListener('click', () => { if ($('chat').open) return; $('chat').show(); read = heard; $('unread').hidden = true; $('log').scrollTop = $('log').scrollHeight; $('message').focus(); });
$('chat-close').addEventListener('click', () => { $('chat').close(); $('chat-open').focus(); });
$('write').addEventListener('submit', async e => {
  e.preventDefault();
  const text = $('message').value.trim(); if (!text) return;
  $('message').value = '';
  try { await api('say', { text }); await load(); } catch (err) { $('message').value = text; if (token) fail(err); }
});

// --- Call ---

let call = null;
$('call-open').addEventListener('click', async () => {
  if (call) return;
  if (!last || !last.call) { fail(new Error(tr('Nobody is in the call yet. The other phone starts it.'))); return; }
  $('chat').close(); $('call').show();
  let ice = [];
  if (RELAY) ice = await api('ice').then(r => r.iceServers || []).catch(() => []);
  // Without https, browsers keep the camera and microphone to themselves: then this side only watches and listens.
  const media = !!navigator.mediaDevices;
  const now = call = new Call($('call-box'), {
    host: false, media: { audio: media, video: media }, ice, name: tr('The other side'),
    send: (to, note) => { api('notes', { send: [note] }).then(got => got.forEach(n => now.note(n))).catch(() => {}); },
    ended: why => { call = null; $('call').close(); if (why) fail(new Error(why)); },
  });
  await now.start();
  while (call === now) {
    try { for (const n of await api('notes', { send: [] })) await now.note(n); } catch (e) {}
    await new Promise(r => setTimeout(r, 700));
  }
});
$('call-close').addEventListener('click', () => { if (call) call.end(''); else $('call').close(); $('call-open').focus(); });
addEventListener('pagehide', () => { if (call) call.end(''); });

function showLevel(level) {
  const word = level ? last.names[level - 1] : tr(last.kind === 'idle' ? 'off' : 'paused');
  $('level').value = level;
  $('level').style.setProperty('--value', level);
  $('level').setAttribute('aria-valuetext', word);
  $('level-out').textContent = word;
}

// The slider sends while it moves, a few times a second at most.
function sendLevel() {
  if (pending === null) return;
  const wait = 250 - (Date.now() - lastSent);
  if (wait > 0) { setTimeout(sendLevel, wait); return; }
  const level = pending; pending = null; lastSent = Date.now();
  api('level', { level }).then(() => fail(null)).catch(e => { if (token) fail(e); });
}
$('level').addEventListener('input', e => {
  dragging = true;
  showLevel(Number(e.target.value));
  const first = pending === null; pending = Number(e.target.value);
  if (first) sendLevel();
});
$('level').addEventListener('change', () => { setTimeout(() => { dragging = false; }, 700); });

function step(by) {
  if (!last || !last.canControl) return;
  const level = (last.level || 0) + by;
  if (level >= 1 && level <= last.maxLevel) act('level', { level });
}
$('less').addEventListener('click', () => step(-1));
$('more').addEventListener('click', () => step(1));
$('pause').addEventListener('click', () => act('level', { level: 0 }));

function stop() { pending = null; feel(0); act('stop', {}); }
$('stop').addEventListener('click', stop);

// A keyboard or TV remote works too. Typing a name or PIN, and shortcuts of the browser, stay as they are.
document.addEventListener('keydown', e => {
  if (!token || !last || e.repeat || e.ctrlKey || e.metaKey || e.altKey) return;
  if (e.key === 'Escape' || e.key === 'MediaStop') { e.preventDefault(); stop(); return; }
  if (!last.canControl || e.target.type === 'text') return;
  if (e.key === '+' || e.key === '=') { e.preventDefault(); step(1); }
  else if (e.key === '-') { e.preventDefault(); step(-1); }
  else if (/^[0-9]$/.test(e.key) && Number(e.key) <= last.maxLevel) { e.preventDefault(); act('level', { level: Number(e.key) }); }
});
$('join').addEventListener('submit', async e => {
  e.preventDefault();
  $('join-error').textContent = '';
  try {
    const r = await api('pair', { pin: $('pin').value, name: $('name').value });
    token = r.token;
    keep.set('t', token);
    $('pin').value = '';
    enter();
  } catch (err) { $('join-error').textContent = err instanceof TypeError ? tr('Not connected to the other phone.') : err.message; }
});

async function begin() {
  if (RELAY) {
    $('where').textContent = tr('From anywhere, locked end to end');
    const link = /^#([\w-]{43})$/.exec(location.hash);
    if (link) {
      if (link[1] !== keep.get('k')) { keep.set('k', link[1]); keep.set('t', null); if (token) leave(''); }
      // Out of the address bar and the history.
      history.replaceState(null, '', location.pathname);
    }
    const key = keep.get('k');
    const problem = !window.crypto || !crypto.subtle ? tr('This page needs https. Whoever runs this server has to switch it on.') : !key ? tr('Open the whole link you were sent. The part after the # is missing.') : '';
    $('join-error').textContent = problem;
    for (const e of $('join').elements) e.disabled = !!problem;
    if (problem) return;
    try { await locked.open(key); } catch (e) { keep.set('k', null); $('join-error').textContent = tr('This link is damaged. Ask for it again.'); return; }
  }
  token = keep.get('t');
  if (token) enter();
}
addEventListener('hashchange', begin);
begin();
