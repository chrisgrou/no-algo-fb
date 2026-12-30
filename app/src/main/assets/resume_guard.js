// Keeps the feed from being thrown away when the app comes back from the background
// (the "returns to top and refreshes far too eagerly" bug).
//
// Three separate things can reset the feed on resume, and only the last one is
// Facebook's own doing:
//   1. Android recreating the Activity (a config change, or process death) — the new
//      WebView reloads the page from its restored history, which is a fresh feed at
//      the top. Handled natively: AndroidManifest's widened configChanges, and
//      FeedActivity holding one WebView for the whole Activity instead of building a
//      new one every time the feed re-enters composition.
//   2. Facebook's own JS timers continuing to run while we're backgrounded, so the
//      feed has already re-fetched itself by the time the user returns. Handled
//      natively too: FeedActivity pauses/resumes the WebView and its timers.
//   3. Facebook's client noticing the page became visible again and re-rendering the
//      feed for it. That's this file: never let the page find out it was hidden.
//
// So document.hidden/visibilityState are pinned to "visible" and the visibility and
// page-transition events are swallowed before any Facebook listener sees them. Every
// one of them is still recorded first (window.__ffwResumeLog, surfaced in the debug
// dump) so a capture taken right after a resume shows what actually fired — and
// whether suppressing it was enough — instead of us guessing again.
//
// What this file does NOT fix: the feed's own virtualized scroller discards far-off
// rendered content while frozen regardless of any of the above, so a long-enough
// backgrounding can still lose the visible scroll position even though none of 1-3
// happened. Actively re-scrolling back to it on resume was tried and
// abandoned — reconstructing that much content visibly
// takes many real seconds no matter how it's paced, which read as worse than just
// leaving the browser's natural post-resume position alone.
(function () {
  if (window.__ffwResumeGuardInstalled) return;
  window.__ffwResumeGuardInstalled = true;

  var LOG_CAP = 120;
  var log = [];
  window.__ffwResumeLog = log;

  function record(entry) {
    log.push(new Date().toISOString().substring(11, 23) + ' ' + entry);
    if (log.length > LOG_CAP) log.shift();
  }

  // For the app too, in one ordered timeline.
  window.__ffwLog = record;

  // Read fresh on every event rather than captured once, so flipping the switch in
  // Settings takes effect without a reload — and so the log keeps recording either way.
  function enabled() {
    try {
      return !window.NativeFlags || window.NativeFlags.getResumeGuardEnabled() !== false;
    } catch (e) {
      return true;
    }
  }

  // Whether this page load was a reload tells us which of the three mechanisms above
  // we're actually fighting: "reload" or "navigate" here right after a resume means
  // the page really was thrown away (1 or 2), while "navigate" from a launch hours ago
  // with a resume logged in between means the DOM survived and any reset came from
  // Facebook's own re-render (3).
  try {
    var nav = performance.getEntriesByType('navigation')[0];
    record('load type=' + (nav ? nav.type : 'unknown') + ' enabled=' + enabled() +
      ', page asked for ' + Math.round(performance.now()) + 'ms ago');
  } catch (e) {
    record('load type=unavailable enabled=' + enabled());
  }

  // Pinned rather than left alone: a Facebook listener that we fail to intercept can
  // still ask the document directly on its next timer tick, and would see "hidden".
  function pin(prop, value) {
    try {
      Object.defineProperty(document, prop, {
        configurable: true,
        get: function () { return value; },
      });
    } catch (e) {
      record('pin failed: ' + prop);
    }
  }

  if (enabled()) {
    pin('hidden', false);
    pin('webkitHidden', false);
    pin('visibilityState', 'visible');
    pin('webkitVisibilityState', 'visible');
  }

  // Deliberately no 'blur'/'focus' here: those share a name with the events every
  // text input fires, and a capturing window listener sees those too — swallowing
  // them would break typing a comment.
  var BLOCKED = [
    'visibilitychange',
    'webkitvisibilitychange',
    'pagehide',
    'pageshow',
    'freeze',
    'resume',
  ];

  // What the page would have been told, had nothing been pinned.
  var realState = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');
  function visibility() {
    try { return realState.get.call(document); } catch (e) { return '?'; }
  }

  // Where the user was when the app was left, and what became of it on the way back: still
  // on the screen, further along the page, or gone with the posts Facebook let go of.
  // A post is known by its longest text, since its place and its numbers change.
  var POSTS = '[data-tracking-duration-id]';

  function mark(post) {
    var longest = '';
    var walker = document.createTreeWalker(post, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      if (walker.currentNode.data.length > longest.length) longest = walker.currentNode.data;
    }
    return longest;
  }

  window.__ffwPostMark = mark;

  var left = null;

  function place() {
    var posts = document.querySelectorAll(POSTS);
    var at = null;
    for (var i = 0; i < posts.length && !at; i++) {
      var r = posts[i].getBoundingClientRect();
      if (r.height > 0 && r.bottom > 80 && r.top < window.innerHeight) at = { post: posts[i], index: i, top: Math.round(r.top) };
    }
    return { y: Math.round(window.scrollY), posts: posts.length, at: at };
  }

  function noteLeaving() {
    var now = place();
    left = { y: now.y, time: Date.now(), mark: now.at ? mark(now.at.post) : '', top: now.at ? now.at.top : 0 };
    record('left at y=' + now.y + ' posts=' + now.posts + (now.at ? ' on post ' + now.at.index : ''));
  }

  function noteReturn(when) {
    if (!left) return;
    var now = place();
    var what = 'no post to look for';
    if (left.mark) {
      what = 'that post is gone';
      var posts = document.querySelectorAll(POSTS);
      for (var i = 0; i < posts.length; i++) {
        if (mark(posts[i]) !== left.mark) continue;
        var top = Math.round(posts[i].getBoundingClientRect().top);
        what = 'that post is ' + (Math.abs(top - left.top) < 5 ? 'where it was' : (top - left.top) + 'px away');
        break;
      }
    }
    record('back ' + when + ': y=' + now.y + ' (was ' + left.y + ') posts=' + now.posts + ', ' + what);
  }

  function follow() {
    if (!left) return;
    record('away for ' + Math.round((Date.now() - left.time) / 1000) + 's');
    [[300, 'at once'], [5000, 'after 5s'], [30000, 'after 30s']].forEach(function (step) {
      var from = left;
      // Left again meanwhile: that is another story.
      setTimeout(function () { if (left === from) { try { noteReturn(step[1]); } catch (e) { /* only a note */ } } }, step[0]);
    });
  }

  function intercept(event) {
    var now = visibility();
    // The prefixed one comes along every time.
    if (event.type !== 'webkitvisibilitychange') record('event ' + event.type + ' visibility=' + now);
    if (event.type === 'visibilitychange') {
      try { if (now === 'hidden') noteLeaving(); else follow(); } catch (e) { /* only a note */ }
    }
    if (!enabled()) return;
    event.stopImmediatePropagation();
    event.stopPropagation();
  }

  // Capture phase on window, which the DOM walks before anything registered on
  // document — where visibilitychange is actually dispatched, and where Facebook's
  // own listener for it lives. That ordering is the whole reason this works despite
  // being injected long after Facebook's scripts ran: we can't get ahead of a
  // same-node listener registered earlier, but we don't have to.
  for (var i = 0; i < BLOCKED.length; i++) {
    window.addEventListener(BLOCKED[i], intercept, true);
  }

  // Facebook has been seen to fetch the feed anew within a second of a return with all of the
  // above held back. What else happens then, and whether it was the user's own finger, for the
  // debug dump. Only noted, nothing is held back.
  ['online', 'offline', 'focus', 'blur'].forEach(function (type) {
    window.addEventListener(type, function (event) {
      if (event.target === window) record('note ' + type);
    }, true);
  });
  var touchNoted = null;
  window.addEventListener('touchstart', function () {
    if (!left || touchNoted === left) return;
    touchNoted = left;
    record('note first touch since');
  }, { capture: true, passive: true });

  // A post that was opened once has been seen not to open again: Facebook took the tap (its
  // data-client-focused-component was on it) and drew the post anew instead. What each tap on
  // the page was on, what came of it, and the ways back, for the debug dump. Only noted.
  function screen() {
    var screens = document.querySelectorAll('[data-mcomponent="MScreen"]');
    var last = screens[screens.length - 1];
    return (last ? last.getAttribute('data-screen-id') : 'none') + ' of ' + screens.length + ' at ' +
      location.pathname + ', history ' + history.length;
  }
  window.addEventListener('click', function (event) {
    if (!event.isTrusted || !event.target.closest) return;
    var on = event.target.closest('[data-action-id]');
    var post = event.target.closest(POSTS);
    var before = screen();
    var what = (post ? 'post ' + post.getAttribute('data-tracking-duration-id') + ' "' + mark(post).slice(0, 15) + '" ' : '') +
      'action ' + (on ? on.getAttribute('data-action-id') : 'none');
    record('tap on ' + what + ' | ' + before);
    // A feed was seen to move a little after a reaction, with nothing here to say why.
    var y = Math.round(window.scrollY);
    var top = post ? Math.round(post.getBoundingClientRect().top) : 0;
    var moves = [];
    [300, 1000, 3000].forEach(function (ms) {
      setTimeout(function () {
        var now = Math.round(window.scrollY) - y;
        var by = post && post.isConnected ? Math.round(post.getBoundingClientRect().top) - top : null;
        moves.push(ms + 'ms: page ' + now + (by === null ? '' : ', post ' + by));
        if (ms === 3000) record('  from y=' + y + ' | ' + moves.join(' | '));
      }, ms);
    });
    setTimeout(function () {
      var now = screen();
      record('  3s later: ' + (now === before ? 'nothing opened' : now) +
        (post && !post.isConnected ? ', post drawn anew' : ''));
    }, 3000);
  }, true);
  window.addEventListener('popstate', function () { record('back or forward to ' + location.pathname); }, true);
  window.addEventListener('error', function (event) {
    if (event.message) record('error: ' + String(event.message).slice(0, 120));
  });

  // ...and stop new listeners for those events from being registered at all, which
  // covers the window-targeted ones (pageshow/pagehide/freeze/resume) that a capturing
  // window listener can't get ahead of. Only the blocked names are affected; every
  // other addEventListener call passes straight through untouched.
  var nativeAdd = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = function (type, listener, options) {
    if (enabled() && listener !== intercept && BLOCKED.indexOf(type) >= 0) {
      record('blocked listener for ' + type);
      return;
    }
    return nativeAdd.call(this, type, listener, options);
  };
})();
