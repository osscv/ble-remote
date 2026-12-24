'use strict';
/* The app's side of a call: it hands notes over and starts it with what the person chose. */
let call = null;
function begin(options) {
  call = new Call(document.getElementById('call-box'), {
    ...options,
    send: (to, note) => Phone.send(to === null ? 0 : to, note),
    ended: why => Phone.ended(why),
  });
  call.start();
}
function take(note, from, name) { if (call) call.note(note, from, name); }
function finish() { if (call) call.end(''); }
