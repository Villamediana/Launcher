// Runs in every page and in every frame of it, before anything of theirs. What
// Chrome does and a WebView cannot be asked to: a page makes no sound of its own
// until the person touches it, and from then on it plays what it likes.
// The WebView's own rule wants a finger on the very frame that plays, at the very
// moment it plays, and marks each player for good as it is made: a player inside a
// frame, commanded by the page round it, never plays at all.
(function () {
  const KEY = 'launcher.sound';
  const P = HTMLMediaElement.prototype, play = P.play;
  const top = window === window.top;
  let free = false;
  // The next page of the same site goes on as this one was.
  try { free = !!sessionStorage.getItem(KEY); } catch (e) {}
  const may = (m) => free || m.muted || !m.volume || !!(navigator.userActivation && navigator.userActivation.hasBeenActive);
  const tell = (w) => { try { w.postMessage(KEY, '*'); } catch (e) {} };

  P.play = function () {
    if (may(this)) return play.call(this);
    return Promise.reject(new DOMException("play() failed because the user didn't interact with the document first.", 'NotAllowedError'));
  };
  // Started by its own attribute, or silent at first and loud afterwards.
  for (const on of ['play', 'volumechange']) document.addEventListener(on, (e) => {
    const m = e.target;
    if (m instanceof HTMLMediaElement && !m.paused && !may(m)) m.pause();
  }, true);

  // The frames the page lets play ask to hear of the first touch.
  const waiting = [];
  if (top) for (const on of ['pointerdown', 'pointerup', 'keydown']) addEventListener(on, (e) => {
    if (free || !e.isTrusted) return;
    free = true;
    try { sessionStorage.setItem(KEY, '1'); } catch (e) {}
    waiting.splice(0).forEach(tell);
  }, true);
  else if (!document.featurePolicy || document.featurePolicy.allowsFeature('autoplay')) tell(window.top);

  addEventListener('message', (e) => {
    if (e.data !== KEY) return;
    e.stopImmediatePropagation();
    if (!top) { if (e.source === window.top) free = true; }
    else if (free) tell(e.source);
    else waiting.push(e.source);
  }, true);
})()
