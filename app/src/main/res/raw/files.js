// Runs in every page as it opens. A system that exports a report makes the file
// inside the page, points a link at it, presses the link and throws the address
// away in the same breath. The download reaches the launcher a moment later, when
// there is nothing left at that address: so the file and its name are held on to
// for a minute (see Downloads.kt).
(function () {
  const KEY = Symbol.for('launcher.files');
  if (window[KEY]) return;
  const F = window[KEY] = { blobs: new Map(), names: new Map() };
  const make = URL.createObjectURL, drop = URL.revokeObjectURL;
  URL.createObjectURL = function (o) { const u = make.call(URL, o); if (o instanceof Blob) F.blobs.set(u, o); return u; };
  URL.revokeObjectURL = function (u) { setTimeout(() => { F.blobs.delete(u); F.names.delete(u); }, 60000); return drop.call(URL, u); };
  const note = (a) => { if (a && a.download && /^(blob|data):/.test(a.href)) F.names.set(a.href, a.download); };
  const A = HTMLAnchorElement.prototype, click = A.click, send = A.dispatchEvent;
  A.click = function () { note(this); return click.call(this); };
  A.dispatchEvent = function (e) { if (e && e.type === 'click') note(this); return send.call(this, e); };
  document.addEventListener('click', (e) => note(e.target && e.target.closest && e.target.closest('a[download]')), true);
})()
