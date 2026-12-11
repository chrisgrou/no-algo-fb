package com.chrisgrou.fbfeedwrapper.sync

/**
 * Where to start. m.facebook.com, not www: www served an "open in the app"
 * interstitial instead of the list, and scanning that returned nothing but
 * "Chrome"/"Firefox"/"Edge" browser-picker links.
 *
 * The user can navigate anywhere from here before scanning — Facebook moves these
 * lists around (the followed-pages list currently lives behind Pages → See all), and
 * a hardcoded URL that quietly lands somewhere else is exactly how the first attempt
 * failed.
 */
const val GROUPS_URL = "https://m.facebook.com/groups/"

/**
 * Scrolls a list page from top to bottom in screen-sized steps, reading the rows on
 * screen at each step (lists unmount rows that scroll out of view, so a single read at
 * the end only sees the last screenful), and reports every candidate with whether it
 * looks like a real source and, if not, why. Nothing is silently dropped: rejected
 * entries are reported too, so the review screen can show them separately.
 *
 * A row is the smallest clickable element containing a picture; its name is its first
 * line of real text. If no such row exists (markup without <img> thumbnails) it falls
 * back to the old broad extraction, with subtitle text cut off the end of each name.
 */
const val AUTO_SYNC_JS = """
(function () {
  if (window.__ffwSyncRunning) return;
  window.__ffwSyncRunning = true;

  var STABLE_ROUNDS_NEEDED = 4;
  var MAX_ROUNDS = 150;
  var STEP_MS = 700;
  var rounds = 0;
  var stableRounds = 0;
  var lastKey = '';

  // Accumulated across the whole scroll, not read once at the end: these lists unmount
  // rows that have scrolled far out of view (a row far above or below the viewport has
  // its content emptied while keeping its height), so a single read at the bottom only
  // saw the last screenful and silently dropped everything scrolled past.
  var acc = {};
  var order = [];

  var CANDIDATE_SELECTOR = 'a[href], [role="link"], [role="button"], [data-action-id]';
  var CHROME_TEXT = [
    'home', 'groups', 'pages', 'discover', 'search', 'menu', 'follow', 'following',
    'see all', 'see more', 'create', 'create a group', 'settings', 'notifications',
    'marketplace', 'friends', 'messages', 'reels', 'chrome', 'firefox', 'edge', 'samsung',
    'use facebook app', 'your groups', 'liked pages', 'pages you may like', 'posts',
    'invites', 'join', 'sort', 'most visited', 'loading...', 'loading', 'back',
  ];
  // The second line of a row (or a discover card), never a name.
  var SUBTITLE_RE = /(\d[\d.,]*\s*[KM]?\+?\s*(new posts?|members?|posts?|likes?|followers?)|updated\s+(about|\d)|posts?\s+a\s+day|last active|pinned|mutual friends?)/i;
  // Facebook's icon font renders as private-use code points (shown as empty boxes).
  var PRIVATE_USE_RE = /[\u{E000}-\u{F8FF}\u{F0000}-\u{FFFFD}\u{100000}-\u{10FFFD}‎‏]/gu;

  function clean(text) {
    return (text || '').replace(PRIVATE_USE_RE, '').replace(/\s+/g, ' ').trim();
  }

  function scroller() {
    return document.querySelector('[data-type="vscroller"]');
  }

  function leafTexts(el) {
    var out = [];
    var all = el.querySelectorAll('*');
    for (var i = 0; i < all.length; i++) {
      var n = all[i];
      if (n.children.length > 0) continue;
      var t = clean(n.textContent);
      if (t) out.push(t);
    }
    if (!out.length) {
      var own = clean(el.textContent);
      if (own) out.push(own);
    }
    return out;
  }

  function hasJoinButton(texts) {
    for (var i = 0; i < texts.length; i++) {
      if (texts[i].toLowerCase() === 'join') return true;
    }
    return false;
  }

  function add(name, href, ok, reason) {
    var key = name.toLowerCase();
    if (acc[key]) {
      // A later, better read of the same row wins over an earlier rejection.
      if (!acc[key].ok && ok) acc[key] = { name: name, href: href, ok: ok, reason: reason };
      return;
    }
    acc[key] = { name: name, href: href, ok: ok, reason: reason };
    order.push(key);
  }

  // Preferred: a row is the smallest clickable element that contains a picture (every
  // group/page/friend row has a thumbnail or avatar; tabs, buttons and menu items don't).
  // Its name is its first line of real text, never the subtitle under it.
  function collectRows() {
    var found = 0;
    var nodes = document.querySelectorAll(CANDIDATE_SELECTOR);
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (!el.querySelector('img')) continue;
      var inner = el.querySelectorAll(CANDIDATE_SELECTOR);
      var containsRow = false;
      for (var j = 0; j < inner.length; j++) {
        if (inner[j].querySelector('img')) { containsRow = true; break; }
      }
      if (containsRow) continue;

      var texts = leafTexts(el);
      var name = '';
      for (var k = 0; k < texts.length; k++) {
        var t = texts[k];
        if (t.length < 2 || t.length > 90) continue;
        if (SUBTITLE_RE.test(t)) continue;
        if (CHROME_TEXT.indexOf(t.toLowerCase()) >= 0) continue;
        name = t;
        break;
      }
      if (!name) continue;
      found++;
      var href = el.getAttribute('href') || '';
      if (hasJoinButton(texts)) add(name, href, false, 'Δεν είσαι μέλος (έχει Join)');
      else add(name, href, true, '');
    }
    return found;
  }

  // Fallback for markup where thumbnails aren't <img>: every clickable element, with
  // whatever trailing subtitle text got glued onto the name cut back off.
  function collectBroad() {
    var nodes = document.querySelectorAll(CANDIDATE_SELECTOR);
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      var texts = leafTexts(el);
      if (!texts.length) continue;
      var name = texts[0];
      var m = /^(.*?)(\d[\d.,]*\s*[KM]?\+?\s*(new posts?|members?|posts?))/i.exec(name);
      if (m && m[1].trim()) name = m[1].trim();
      if (name.length < 2 || name.length > 90) continue;
      if (CHROME_TEXT.indexOf(name.toLowerCase()) >= 0) continue;
      if (SUBTITLE_RE.test(name)) continue;
      add(name, el.getAttribute('href') || '', true, '');
    }
  }

  var usedRows = 0;

  function readPage() {
    usedRows += collectRows();
  }

  function finish() {
    if (usedRows === 0) collectBroad();
    var out = [];
    for (var i = 0; i < order.length; i++) out.push(acc[order[i]]);
    window.__ffwSyncRunning = false;
    if (window.NativeSync) window.NativeSync.onComplete(JSON.stringify(out));
  }

  function step() {
    var sc = scroller();
    var before = (window.scrollY || 0) + '|' + (sc ? sc.scrollTop : 0) + '|' +
      document.body.scrollHeight;
    readPage();
    var dy = Math.round(window.innerHeight * 0.7);
    if (sc) sc.scrollTop = sc.scrollTop + dy;
    window.scrollBy(0, dy);
    rounds++;

    var after = (window.scrollY || 0) + '|' + (sc ? sc.scrollTop : 0) + '|' +
      document.body.scrollHeight;
    // "Stable" means a scroll step neither moved the page nor grew it: the true end.
    if (after === before && after === lastKey) stableRounds++; else stableRounds = 0;
    lastKey = after;

    if (window.NativeSync) window.NativeSync.onProgress(rounds, order.length);

    if (stableRounds >= STABLE_ROUNDS_NEEDED || rounds >= MAX_ROUNDS) {
      readPage();
      finish();
      return;
    }
    setTimeout(step, STEP_MS);
  }

  // Start from the top so rows above wherever the user happened to be aren't missed.
  var sc0 = scroller();
  if (sc0) sc0.scrollTop = 0;
  window.scrollTo(0, 0);
  setTimeout(step, 600);
})();
"""
