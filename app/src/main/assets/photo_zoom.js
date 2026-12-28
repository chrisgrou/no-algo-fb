// Two fingers on a photo make it larger, wherever it is: in the feed, in a post, in
// Facebook's own photo screen. Facebook's page has nothing for that.
//
// The photo is shown again over the page, from the same address, and it is that copy the
// fingers move. Made small again it goes, and the page is as it was. Meanwhile nothing of
// what the fingers do reaches Facebook.
(function () {
  if (window.__ffwCloseZoom) return;

  var MAX = 6;
  // Let go smaller than this, it goes back to its place.
  var STAYS = 1.08;
  var root = document.documentElement;

  var box = null;
  var copy = null;
  var fit = null; // the copy's size at scale 1, the whole photo on the screen
  var at = { s: 1, x: 0, y: 0 };
  var from = null; // where the fingers and the photo were when their number last changed

  function tell(open) {
    try { window.NativeMedia.onZoom(open); } catch (e) { /* not in the app */ }
  }

  function middle(touches) {
    if (touches.length === 1) return { x: touches[0].clientX, y: touches[0].clientY, d: 0 };
    var a = touches[0];
    var b = touches[1];
    return {
      x: (a.clientX + b.clientX) / 2,
      y: (a.clientY + b.clientY) / 2,
      d: Math.max(1, Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY)),
    };
  }

  // Photos can't be tapped themselves, so elementFromPoint gives what lies around or over
  // them. The nearest thing around it with a photo at that point is the screen on top;
  // Facebook leaves the feed in place under a photo that is open.
  function photoAt(x, y) {
    for (var el = document.elementFromPoint(x, y); el; el = el.parentElement) {
      var images = el.tagName === 'IMG' ? [el] : el.getElementsByTagName('img');
      for (var i = images.length - 1; i >= 0; i--) {
        var r = images[i].getBoundingClientRect();
        if (x < r.left || x > r.right || y < r.top || y > r.bottom) continue;
        if (r.width < window.innerWidth * 0.45 || r.height < 90 || images[i].naturalWidth < 100) continue;
        if (images[i].closest('[data-type="video"]')) continue;
        if (getComputedStyle(images[i]).visibility === 'hidden') continue;
        return images[i];
      }
    }
    return null;
  }

  function place(smoothly) {
    copy.style.transition = smoothly ? 'transform .18s ease-out' : 'none';
    copy.style.transform = 'translate(' + at.x + 'px,' + at.y + 'px) scale(' + at.s + ')';
  }

  function button(what, text) {
    var el = document.createElement('div');
    el.setAttribute('data-ffw-do', what);
    el.setAttribute('role', 'button');
    el.textContent = text;
    el.style.cssText = 'padding:13px 20px;border-radius:24px;background:rgba(32,38,44,.92);color:#fff;' +
      'font:500 15px sans-serif;';
    return el;
  }

  function open(photo) {
    var r = photo.getBoundingClientRect();
    var vw = window.innerWidth;
    var vh = window.innerHeight;
    var w = photo.naturalWidth;
    var h = photo.naturalHeight;
    var k = Math.min(vw / w, vh / h);
    fit = { w: w * k, h: h * k };
    var whole = getComputedStyle(photo).objectFit === 'contain';
    // Starts exactly over the one on the page.
    at = {
      s: Math[whole ? 'min' : 'max'](r.width / fit.w, r.height / fit.h),
      x: r.left + r.width / 2 - vw / 2,
      y: r.top + r.height / 2 - vh / 2,
    };
    copy = document.createElement('img');
    copy.src = photo.currentSrc || photo.src;
    copy.style.cssText = 'position:absolute;left:' + (vw - fit.w) / 2 + 'px;top:' + (vh - fit.h) / 2 + 'px;' +
      'width:' + fit.w + 'px;height:' + fit.h + 'px;max-width:none;will-change:transform;pointer-events:none;';
    var buttons = document.createElement('div');
    buttons.style.cssText = 'position:absolute;left:0;right:0;bottom:28px;display:none;justify-content:center;gap:12px;';
    buttons.appendChild(button('close', 'Κλείσιμο'));
    buttons.appendChild(button('save', 'Αποθήκευση'));
    box = document.createElement('div');
    box.id = '__ffwZoom';
    box.style.cssText = 'position:fixed;left:0;top:0;right:0;bottom:0;z-index:2147483647;overflow:hidden;' +
      'background:#000;touch-action:none;user-select:none;-webkit-user-select:none;';
    box.appendChild(copy);
    box.appendChild(buttons);
    root.appendChild(box);
    place(false);
    tell(true);
  }

  function close() {
    if (!box) return;
    box.remove();
    box = copy = fit = from = null;
    tell(false);
  }
  window.__ffwCloseZoom = close;

  function hold(touches) {
    from = touches.length ? { m: middle(touches), at: { s: at.s, x: at.x, y: at.y } } : null;
  }

  function move(touches) {
    if (!from) return;
    var m = middle(touches);
    var s = from.m.d && m.d ? Math.min(MAX, Math.max(0.5, from.at.s * m.d / from.m.d)) : from.at.s;
    var cx = window.innerWidth / 2;
    var cy = window.innerHeight / 2;
    // What was between the fingers stays between them.
    at.x = m.x - cx - (from.m.x - cx - from.at.x) * s / from.at.s;
    at.y = m.y - cy - (from.m.y - cy - from.at.y) * s / from.at.s;
    at.s = s;
    place(false);
  }

  // No further than its edges, and in the middle where it is smaller than the screen.
  function settle() {
    if (at.s < STAYS) {
      close();
      return;
    }
    var x = Math.max(0, (fit.w * at.s - window.innerWidth) / 2);
    var y = Math.max(0, (fit.h * at.s - window.innerHeight) / 2);
    at.x = Math.min(x, Math.max(-x, at.x));
    at.y = Math.min(y, Math.max(-y, at.y));
    place(true);
    box.lastChild.style.display = 'flex';
  }

  // Facebook saw the first finger come and would wait for it, for a long press or a swipe.
  function takeBack(touch) {
    var target = touch.target;
    try {
      target.dispatchEvent(new TouchEvent('touchcancel', { bubbles: true, changedTouches: [touch] }));
      target.dispatchEvent(new PointerEvent('pointercancel', { bubbles: true, pointerType: 'touch' }));
    } catch (e) { /* it only waits, then */ }
  }

  function keep(e) {
    if (e.cancelable) e.preventDefault();
    e.stopImmediatePropagation();
  }

  function onTouch(e) {
    if (!e.isTrusted) return;
    if (!box) {
      if (e.type !== 'touchstart' || e.touches.length !== 2 || !e.cancelable) return;
      var m = middle(e.touches);
      var photo = photoAt(m.x, m.y);
      if (!photo) return;
      takeBack(e.touches[0]);
      open(photo);
      hold(e.touches);
      keep(e);
      return;
    }
    // Left to become a click.
    if (e.target.closest && e.target.closest('[data-ffw-do]')) {
      e.stopImmediatePropagation();
      return;
    }
    keep(e);
    if (e.type === 'touchmove') {
      move(e.touches);
    } else {
      hold(e.touches);
      if (!e.touches.length) settle();
    }
  }

  ['touchstart', 'touchmove', 'touchend', 'touchcancel'].forEach(function (type) {
    window.addEventListener(type, onTouch, { capture: true, passive: false });
  });
  ['pointerdown', 'pointermove', 'pointerup', 'pointercancel', 'mousedown', 'mouseup', 'contextmenu', 'click'].forEach(function (type) {
    window.addEventListener(type, function (e) {
      if (!box || !e.isTrusted) return;
      e.stopImmediatePropagation();
      if (type === 'contextmenu') e.preventDefault();
      if (type !== 'click') return;
      e.preventDefault();
      var to = e.target.closest && e.target.closest('[data-ffw-do]');
      if (!to) return;
      if (to.getAttribute('data-ffw-do') === 'close') close();
      else save(copy.src);
    }, true);
  });

  // What is on the screen is already here: no waiting for Facebook to prepare it.
  function save(src) {
    if (/^(blob|data):/.test(src)) {
      if (window.__ffwResolveImageForSave) window.__ffwResolveImageForSave(src);
      return;
    }
    try { window.NativeMedia.onImageUrl(src); } catch (e) { /* not in the app */ }
  }
})();
