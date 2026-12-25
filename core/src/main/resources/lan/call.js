'use strict';
/*
 * Video and voice, straight from device to device. The two sides only pass a few notes to find each
 * other: through the phone on the same Wi-Fi, or locked through the person's own server.
 *
 * new Call(box, { host, media, ice, send(to, note), ended(why), text }): draws itself into `box`.
 * The host answers everybody who calls; whoever joined calls the host.
 */
class Call {
  static ICONS = {
    mic: 'M12 14a3 3 0 0 0 3-3V5a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3zm5-3a5 5 0 0 1-10 0H5a7 7 0 0 0 6 6.9V21h2v-3.1A7 7 0 0 0 19 11z',
    camera: 'M17 10.5V7a1 1 0 0 0-1-1H4a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-3.5l4 4v-11z',
    turn: 'M12 5V1L7 6l5 5V7a5 5 0 0 1 4.6 7l1.5 1.5A7 7 0 0 0 12 5zm0 12a5 5 0 0 1-4.6-7L5.9 8.5A7 7 0 0 0 12 19v4l5-5-5-5z',
    end: 'M12 9c-1.6 0-3.2.2-4.6.7v3.100c0 .4-.2.7-.6.9-1 .5-1.900 1.100-2.700 1.800a1 1 0 0 1-1.400 0L.3 13.100a1 1 0 0 1 0-1.400A17 17 0 0 1 12 7a17 17 0 0 1 11.700 4.700 1 1 0 0 1 0 1.400l-2.400 2.400a1 1 0 0 1-1.400 0c-.8-.7-1.700-1.300-2.700-1.800a1 1 0 0 1-.6-.9V9.700C15.200 9.200 13.600 9 12 9z',
  };

  constructor(box, options) {
    this.o = options; this.peers = new Map(); this.local = null; this.front = true; this.over = false;
    this.others = document.createElement('div'); this.others.className = 'call-others';
    this.status = document.createElement('p'); this.status.className = 'call-status'; this.status.setAttribute('role', 'status');
    this.mine = document.createElement('video'); this.mine.className = 'call-mine'; this.mine.muted = true; this.mine.playsInline = true; this.mine.autoplay = true; this.mine.hidden = true;
    this.mine.setAttribute('aria-label', tr('You'));
    const bar = document.createElement('div'); bar.className = 'call-bar';
    this.mic = this.button('mic', tr('Microphone'), () => this.toggle('audio', this.mic));
    this.camera = this.button('camera', tr('Camera'), () => this.toggle('video', this.camera));
    this.flip = this.button('turn', tr('Other camera'), () => this.other());
    bar.append(this.mic, this.camera, this.flip, this.button('end', tr('End the call'), () => this.end('')));
    bar.lastChild.classList.add('call-end');
    box.replaceChildren(this.others, this.status, this.mine, bar);
  }

  button(icon, label, onClick) {
    const b = document.createElement('button'); b.type = 'button'; b.setAttribute('aria-label', label);
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg'); svg.setAttribute('viewBox', '0 0 24 24'); svg.setAttribute('aria-hidden', 'true');
    const path = document.createElementNS('http://www.w3.org/2000/svg', 'path'); path.setAttribute('d', Call.ICONS[icon]);
    svg.append(path); b.append(svg); b.addEventListener('click', onClick);
    return b;
  }

  say(text) { this.status.textContent = text; this.status.hidden = !text; }

  async start() {
    const want = this.o.media || {};
    if ((want.audio || want.video) && navigator.mediaDevices) {
      try {
        this.local = await navigator.mediaDevices.getUserMedia({ audio: want.audio && { echoCancellation: true, noiseSuppression: true }, video: want.video && { facingMode: 'user', width: { ideal: 960 }, height: { ideal: 540 } } });
      } catch (e) { this.local = null; }
    }
    if (this.over) { this.free(); return; }
    this.show();
    if (this.o.host) this.say(tr('Waiting for the others to join the call…'));
    else await this.ring();
  }

  track(kind) { return this.local && this.local.getTracks().find(t => t.kind === kind) || null; }

  show() {
    const audio = this.track('audio'), video = this.track('video');
    for (const [b, t] of [[this.mic, audio], [this.camera, video]]) { b.hidden = !t; b.setAttribute('aria-pressed', String(!!t && t.enabled)); }
    this.flip.hidden = !video || !matchMedia('(pointer: coarse)').matches;
    this.mine.hidden = !video || !video.enabled;
    if (video) this.mine.srcObject = new MediaStream([video]);
    this.mine.classList.toggle('mirror', this.front);
  }

  toggle(kind) { const t = this.track(kind); if (t) { t.enabled = !t.enabled; this.show(); } }

  async other() {
    const old = this.track('video'); if (!old) return;
    this.front = !this.front;
    old.stop(); this.local.removeTrack(old);
    try {
      const next = (await navigator.mediaDevices.getUserMedia({ video: { facingMode: this.front ? 'user' : 'environment', width: { ideal: 960 }, height: { ideal: 540 } } })).getVideoTracks()[0];
      if (this.over) { next.stop(); return; }
      this.local.addTrack(next);
      for (const p of this.peers.values()) for (const s of p.pc.getSenders()) if (s.track === old || s.video) { s.video = true; await s.replaceTrack(next); }
    } catch (e) { this.say(tr('The other camera does not work.')); }
    this.show();
  }

  peer(who, name) {
    const pc = new RTCPeerConnection({ iceServers: this.o.ice || [] });
    const video = document.createElement('video'); video.playsInline = true; video.autoplay = true; video.setAttribute('aria-label', name || tr('The other side'));
    const stream = new MediaStream(); video.srcObject = stream;
    const p = { pc, video, stream, name };
    this.drop(who); this.peers.set(who, p); this.others.append(video);
    pc.addEventListener('track', e => { stream.addTrack(e.track); video.srcObject = stream; video.play().catch(() => this.say(tr('Tap the picture to hear the sound.'))); });
    video.addEventListener('click', () => { video.play().then(() => this.say('')).catch(() => {}); });
    pc.addEventListener('connectionstatechange', () => {
      if (this.peers.get(who) !== p) return;
      if (pc.connectionState === 'connected') { clearTimeout(p.timer); this.say(''); }
      if (pc.connectionState === 'disconnected') this.say(tr('The connection is weak…'));
      if (pc.connectionState === 'failed') this.lost(who);
    });
    p.timer = setTimeout(() => { if (pc.connectionState !== 'connected') this.lost(who); }, 25000);
    return p;
  }

  lost(who) {
    this.drop(who);
    if (this.o.host) this.say(this.peers.size ? '' : tr('The direct connection did not work. Some networks need a TURN server.'));
    else this.end(tr('The direct connection did not work. Some networks need a TURN server.'));
  }

  drop(who) {
    const p = this.peers.get(who); if (!p) return;
    this.peers.delete(who); clearTimeout(p.timer); p.pc.close(); p.video.srcObject = null; p.video.remove();
  }

  /** All ways to reach this device in one note: simpler and quick enough with one server. */
  async ready(pc) {
    if (pc.iceGatheringState !== 'complete') {
      await Promise.race([new Promise(r => pc.addEventListener('icegatheringstatechange', () => { if (pc.iceGatheringState === 'complete') r(); })), new Promise(r => setTimeout(r, 2500))]);
    }
    return pc.localDescription.sdp;
  }

  async ring() {
    this.say(tr('Calling…'));
    this.id = Array.from(crypto.getRandomValues(new Uint8Array(6)), b => b.toString(16).padStart(2, '0')).join('');
    const { pc } = this.peer('host', this.o.name);
    for (const kind of ['audio', 'video']) { const t = this.track(kind); pc.addTransceiver(t || kind, { direction: t ? 'sendrecv' : 'recvonly' }); }
    await pc.setLocalDescription(await pc.createOffer());
    this.o.send(null, JSON.stringify({ t: 'offer', id: this.id, sdp: await this.ready(pc) }));
  }

  /** A note from the other side; the host also hears who it is from. */
  async note(text, from, name) {
    let m; try { m = JSON.parse(text); } catch (e) { return; }
    if (this.over || typeof m !== 'object' || !m) return;
    try {
      if (this.o.host) {
        if (m.t === 'bye') { this.drop(from); if (!this.peers.size) this.say(tr('Waiting for the others to join the call…')); }
        if (m.t !== 'offer' || (!this.peers.has(from) && this.peers.size >= 4)) return;
        const { pc } = this.peer(from, name);
        await pc.setRemoteDescription({ type: 'offer', sdp: String(m.sdp) });
        for (const tr of pc.getTransceivers()) { const t = this.track(tr.receiver.track.kind); if (t) { await tr.sender.replaceTrack(t); tr.direction = 'sendrecv'; } }
        await pc.setLocalDescription(await pc.createAnswer());
        this.o.send(from, JSON.stringify({ t: 'answer', id: m.id, sdp: await this.ready(pc) }));
      } else if (m.t === 'answer' && m.id === this.id) await this.peers.get('host')?.pc.setRemoteDescription({ type: 'answer', sdp: String(m.sdp) });
      else if (m.t === 'bye') this.end(tr('The call has ended.'), true);
    } catch (e) { this.lost(this.o.host ? from : 'host'); }
  }

  free() { if (this.local) for (const t of this.local.getTracks()) t.stop(); this.local = null; }

  end(why, quiet) {
    if (this.over) return;
    this.over = true;
    if (!quiet) for (const who of this.o.host ? this.peers.keys() : [null]) this.o.send(who, JSON.stringify({ t: 'bye', id: this.id }));
    for (const who of [...this.peers.keys()]) this.drop(who);
    this.free(); this.mine.srcObject = null;
    this.o.ended(why || '');
  }
}
