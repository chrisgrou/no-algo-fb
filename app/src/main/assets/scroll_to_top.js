// Floating "back to top" button, bottom-center (Feature: scroll to top). Shown once
// the user has scrolled down meaningfully on the main feed, hidden near the top and
// on any other screen (a post, Replies, ...) — purely additive, same approach as
// bookmarks_nav.js: an independent element of our own, never a mutation of
// Facebook's own DOM. Togglable from Settings → Βελτιώσεις (see
// FeedDisplayPreferences.showScrollTopButton), same on/off-in-Settings shape as the
// hide-reactions/hide-suggested toggles in feed_display.js.
(function () {
  if (window.__ffwScrollTopInstalled) return;
  window.__ffwScrollTopInstalled = true;

  var SHOW_THRESHOLD = 600;

  function scroller() {
    return document.querySelector('[data-type="vscroller"]') || document.scrollingElement || document.body;
  }

  function currentY() {
    var sc = scroller();
    return sc.scrollTop || window.scrollY || 0;
  }

  function buttonSize() {
    try {
      var size = window.NativeDisplay ? window.NativeDisplay.getButtonSize() : 48;
      return size > 0 ? size : 48;
    } catch (e) {
      return 48;
    }
  }

  function toTop() {
    var sc = scroller();
    if (sc.scrollTo) sc.scrollTo({ top: 0, behavior: 'smooth' });
    else sc.scrollTop = 0;
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }

  var button = null;

  function ensureButton() {
    if (button) return button;
    button = document.createElement('div');
    button.id = '__ffwScrollTopButton';
    button.setAttribute('role', 'button');
    button.setAttribute('aria-label', 'Επιστροφή στην κορυφή');
    button.style.position = 'fixed';
    button.style.left = '50%';
    // Where a thumb is, rather than at the very edge: 20 was hard to press, 76 too high.
    button.style.bottom = '48px';
    button.style.transform = 'translateX(-50%)';
    button.style.borderRadius = '50%';
    button.style.display = 'none';
    button.style.alignItems = 'center';
    button.style.justifyContent = 'center';
    button.style.background = 'rgba(24,25,26,0.35)';
    // Slightly yellow rather than plain white, so that it stands out against the
    // semi-transparent dark background.
    button.style.color = '#ffd966';
    button.style.fontWeight = 'bold';
    button.style.lineHeight = '1';
    button.style.zIndex = '999999';
    button.style.boxShadow = '0 2px 6px rgba(0,0,0,0.2)';

    // A "›" turned to point up.
    var glyph = document.createElement('span');
    glyph.textContent = '›';
    glyph.style.display = 'inline-block';
    glyph.style.transform = 'rotate(-90deg)';
    button.appendChild(glyph);

    button.addEventListener('click', function (e) {
      e.preventDefault();
      e.stopPropagation();
      toTop();
    });

    document.body.appendChild(button);
    return button;
  }

  function enabled() {
    try {
      return !window.NativeDisplay || window.NativeDisplay.getShowScrollTopButton();
    } catch (e) {
      return true;
    }
  }

  // With the app's own look (dress.js) it is a labelled pill that comes along with the
  // app's bar: on the way up.
  var lastY = 0;
  var goingUp = false;
  // A tap may be opening a post or a comment box. Gone at once, and until a finger scrolls
  // again: what the tap led to is only noticed a little later, and the keyboard coming up
  // moves the page too.
  var tapped = false;

  function look() {
    try {
      var l = JSON.parse(window.NativeDress.getLook());
      return l.on && l.bar ? l : null;
    } catch (e) {
      return null;
    }
  }

  function asPill(el, colors, size) {
    var arrow = 'M4 12l1.41 1.41L11 7.83V20h2V7.83l5.58 5.59L20 12l-8-8-8 8z';
    if (el.getAttribute('data-ffw-pill') !== '1') {
      el.setAttribute('data-ffw-pill', '1');
      el.textContent = '';
      var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
      svg.setAttribute('viewBox', '0 0 24 24');
      svg.style.height = svg.style.width = '1.4em';
      svg.style.fill = 'currentColor';
      var path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
      path.setAttribute('d', arrow);
      svg.appendChild(path);
      el.appendChild(svg);
      el.appendChild(document.createTextNode('Κορυφή'));
    }
    var s = el.style;
    s.width = 'auto';
    s.height = size + 'px';
    s.padding = '0 ' + Math.round(size * 0.46) + 'px 0 ' + Math.round(size * 0.36) + 'px';
    s.gap = '8px';
    s.borderRadius = size / 2 + 'px';
    s.fontSize = Math.round(size * 0.32) + 'px';
    s.fontFamily = 'Roboto, sans-serif';
    s.fontWeight = '600';
    s.background = colors.accent;
    s.color = colors.onAccent;
  }

  function update() {
    var y = currentY();
    var inView = window.__ffwFeedInView();
    if (Math.abs(y - lastY) > 4) {
      // Scrolling anything but the feed says nothing about the feed.
      goingUp = inView && y < lastY;
      lastY = y;
    }
    if (!inView) goingUp = false;
    var colors = look();
    var el = ensureButton();
    if (!colors && el.getAttribute('data-ffw-pill') === '1') {
      // The look was switched off: start over with the plain round one.
      el.remove();
      button = null;
      el = ensureButton();
    }
    var visible = inView && !tapped && y > SHOW_THRESHOLD && (!colors || goingUp) && enabled();
    if (!visible) {
      el.style.display = 'none';
      return;
    }
    var size = buttonSize();
    if (colors) {
      asPill(el, colors, size);
    } else {
      el.style.width = size + 'px';
      el.style.height = size + 'px';
      el.style.fontSize = Math.round(size * 0.46) + 'px';
    }
    el.style.display = 'flex';
  }

  // Re-applies the enabled/disabled preference immediately when the user flips the
  // Settings toggle, same shape as feed_display.js's __ffwRefreshDisplay.
  window.__ffwRefreshScrollTop = update;

  update();

  window.addEventListener('scroll', update, { passive: true, capture: true });
  window.addEventListener('resize', update);
  // Not 'click', which Facebook may keep to itself.
  var from = null;
  window.addEventListener('touchstart', function (e) {
    from = e.touches[0];
  }, { passive: true, capture: true });
  window.addEventListener('touchmove', function (e) {
    var to = e.touches[0];
    if (!from || Math.abs(to.clientX - from.clientX) + Math.abs(to.clientY - from.clientY) < 12) return;
    from = null;
    tapped = false;
  }, { passive: true, capture: true });
  window.addEventListener('touchend', function (e) {
    if (!from) return;
    from = null;
    if (button && button.contains(e.target)) {
      // While the feed is still moving a tap only stops it, and no click follows.
      toTop();
      return;
    }
    tapped = true;
    goingUp = false;
    update();
  }, { passive: true, capture: true });

  // document.title changes when opening/leaving a post, but that isn't a scroll or a
  // DOM mutation this script would otherwise see — a lightweight poll is simpler and
  // cheaper here than wiring a MutationObserver onto <title> for something that only
  // needs to be noticed within a second or so of it happening.
  setInterval(update, 500);
})();
