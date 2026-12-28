// Floating "previous / next post" buttons, bottom-right (Feature: post navigation).
// Jumps to whichever visible post — the same [data-tracking-duration-id] cards
// feed_filter.js already scans, skipping nested (shared/quoted) and hidden ones the
// same way that script does — sits just above or below the current one, aligning its
// own top edge with the top of the scroller. Purely additive, never touches
// Facebook's own DOM: an independent pair of elements of our own painted on top, same
// approach as scroll_to_top.js/nav_override.js. Togglable from Settings → Βελτιώσεις
// (see FeedDisplayPreferences.showPostNavButtons), and only ever shown on the main
// feed — see isFeedPage() below.
(function () {
  if (window.__ffwPostNavInstalled) return;
  window.__ffwPostNavInstalled = true;

  var POST_SELECTOR = '[data-tracking-duration-id]';
  var HIDDEN_ATTR = 'data-ffw-hidden';
  var EDGE_THRESHOLD = 8;

  // Same check feed_filter.js's own isFeedPage() uses — see the long comment there for
  // why BOTH document.title and location.pathname are required: title alone missed a
  // post's own permalink page (story.php), which keeps title "Facebook" but changes
  // the path; pathname alone misses the "Replies" screen, which keeps the path "/"
  // but changes the title. Only requiring both to agree correctly excludes either.
  // These buttons only make sense scrolling through the feed itself.
  function isFeedPage() {
    return document.title === 'Facebook' && (location.pathname === '/' || location.pathname === '');
  }

  function scroller() {
    return document.querySelector('[data-type="vscroller"]') || document.scrollingElement || document.body;
  }

  // The "top of the screen" a post should align to isn't the raw viewport edge (y=0)
  // — Facebook's own top tab bar sits on top of the content and, right at the top of
  // the feed, can occupy up to ~50-90px of screen space. A first attempt at this
  // assumed the bar disappears (height/display collapses) once scrolled down at all,
  // the same way nav_bar_watchdog.js's *stuck-hidden bug* does — but a fresh capture
  // at scrollY≈1523 showed the bar still fully intact (display:flex, height:50,
  // visibility:visible), just scrolled up off-screen (rect.top -1480, rect.bottom
  // -1430) like any other normal in-flow content. Using rect.bottom unconditionally
  // whenever height>0 (true almost everywhere, not just near the top) meant this
  // returned a large *negative* number for virtually the entire feed — breaking
  // next/prev everywhere except right at the very top, which is what was actually
  // reported as "the buttons don't do anything" rather than just a top-of-feed edge
  // case. Clamping to 0 fixes that: only when the bar's own bottom edge is still
  // below the viewport's own top (i.e. it's genuinely covering something right now)
  // does this return anything but 0.
  function contentTop() {
    // The app's own bar (dress.js) lies over the page.
    var bar = document.documentElement.getAttribute('data-ffw-bar');
    return Math.max(bar === 'mine' || bar === 'all' ? 58 : 0, facebookTop());
  }

  function facebookTop() {
    var tablist = document.querySelector('[role="tablist"]');
    if (!tablist) return 0;
    if (getComputedStyle(tablist).display === 'none') return 0;
    var rect = tablist.getBoundingClientRect();
    return Math.max(0, rect.bottom);
  }

  function visiblePosts() {
    var all = document.querySelectorAll(POST_SELECTOR);
    var out = [];
    for (var i = 0; i < all.length; i++) {
      var post = all[i];
      if (post.parentElement && post.parentElement.closest(POST_SELECTOR)) continue;
      if (post.hasAttribute(HIDDEN_ATTR)) continue;
      var rect = post.getBoundingClientRect();
      if (rect.width === 0 || rect.height === 0) continue;
      out.push(post);
    }
    return out;
  }

  // Writes the scroll to both the vscroller element and window, same as
  // scroll_to_top.js's own click handler — which one is actually the live scrolling
  // entity here has never been pinned down with certainty (a fresh capture confirmed
  // window.scrollY moves as expected, but that doesn't rule out the vscroller's own
  // scrollTop being the inert one, or vice versa), and scroll_to_top.js's identical
  // dual-write is the one part of this app already confirmed working on-device.
  // getBoundingClientRect().top is always viewport-relative regardless of which
  // element actually owns the scroll, so the same delta applies to both.
  function scrollToPost(post) {
    var sc = scroller();
    var delta = post.getBoundingClientRect().top - contentTop();
    var scTarget = sc.scrollTop + delta;
    if (sc.scrollTo) sc.scrollTo({ top: scTarget, behavior: 'smooth' });
    else sc.scrollTop = scTarget;
    window.scrollTo({ top: window.scrollY + delta, behavior: 'smooth' });
  }

  // First post below the visible content top — the post already aligned there has
  // top <= contentTop() + EDGE_THRESHOLD, so this naturally skips it and lands on the
  // next one, whether the current one is fully in view or only partway scrolled past.
  function nextPost() {
    var top = contentTop();
    var posts = visiblePosts();
    for (var i = 0; i < posts.length; i++) {
      if (posts[i].getBoundingClientRect().top > top + EDGE_THRESHOLD) return posts[i];
    }
    return null;
  }

  // Mirror of nextPost(): the last post whose top has already scrolled above the
  // visible content area.
  function prevPost() {
    var top = contentTop();
    var posts = visiblePosts();
    for (var i = posts.length - 1; i >= 0; i--) {
      if (posts[i].getBoundingClientRect().top < top - EDGE_THRESHOLD) return posts[i];
    }
    return null;
  }

  function buttonSize() {
    try {
      var size = window.NativeDisplay ? window.NativeDisplay.getButtonSize() : 52;
      return size > 0 ? size : 52;
    } catch (e) {
      return 52;
    }
  }

  var prevButton = null;
  var nextButton = null;

  function makeButton(id, label, ariaLabel) {
    var btn = document.createElement('div');
    btn.id = id;
    btn.setAttribute('role', 'button');
    btn.setAttribute('aria-label', ariaLabel);
    btn.style.position = 'fixed';
    btn.style.bottom = '16px';
    btn.style.borderRadius = '50%';
    btn.style.display = 'none';
    btn.style.alignItems = 'center';
    btn.style.justifyContent = 'center';
    btn.style.background = 'rgba(24,25,26,0.35)';
    // Slightly yellow rather than plain white, so the glyph itself stands out
    // against the semi-transparent dark background instead of blending in.
    btn.style.color = '#ffd966';
    btn.style.fontWeight = 'bold';
    btn.style.lineHeight = '1';
    btn.style.zIndex = '999999';
    btn.style.boxShadow = '0 2px 6px rgba(0,0,0,0.2)';
    btn.textContent = label;
    document.body.appendChild(btn);
    return btn;
  }

  function ensureButtons() {
    if (!prevButton) {
      prevButton = makeButton('__ffwPrevPostButton', '‹', 'Προηγούμενο post');
      prevButton.addEventListener('click', function (e) {
        e.preventDefault();
        e.stopPropagation();
        var p = prevPost();
        if (p) scrollToPost(p);
      });
    }
    if (!nextButton) {
      nextButton = makeButton('__ffwNextPostButton', '›', 'Επόμενο post');
      nextButton.addEventListener('click', function (e) {
        e.preventDefault();
        e.stopPropagation();
        var n = nextPost();
        if (n) scrollToPost(n);
      });
    }
  }

  // Sizes and positions both buttons together — next sits flush against the right
  // edge, prev sits just to its left with an 8px gap, and since the gap depends on
  // the (now user-adjustable) size, both need recomputing together whenever it
  // changes rather than once at creation time.
  function layoutButtons() {
    var size = buttonSize();
    [prevButton, nextButton].forEach(function (btn) {
      btn.style.width = size + 'px';
      btn.style.height = size + 'px';
      btn.style.fontSize = Math.round(size * 0.46) + 'px';
    });
    nextButton.style.right = '16px';
    prevButton.style.right = (16 + size + 8) + 'px';
  }

  function enabled() {
    try {
      return !window.NativeDisplay || window.NativeDisplay.getShowPostNavButtons();
    } catch (e) {
      return true;
    }
  }

  function update() {
    ensureButtons();
    layoutButtons();
    var on = isFeedPage() && enabled();
    prevButton.style.display = on && prevPost() ? 'flex' : 'none';
    nextButton.style.display = on && nextPost() ? 'flex' : 'none';
  }

  // Re-applies the enabled/disabled preference immediately when the user flips the
  // Settings toggle, same shape as scroll_to_top.js's __ffwRefreshScrollTop.
  window.__ffwRefreshPostNav = update;

  // Scanning every post's rect on each raw scroll event would run dozens of times per
  // fling on a long feed; batching to one check per animation frame keeps this cheap
  // the same way feed_filter.js's own scroll/mutation handling already is.
  var raf = null;
  function scheduleUpdate() {
    if (raf) return;
    raf = requestAnimationFrame(function () {
      raf = null;
      update();
    });
  }

  update();

  window.addEventListener('scroll', scheduleUpdate, { passive: true, capture: true });

  var timer = null;
  var observer = new MutationObserver(function () {
    if (timer) return;
    timer = setTimeout(function () {
      timer = null;
      update();
    }, 200);
  });
  observer.observe(document.body, { childList: true, subtree: true });

  // document.title changes when opening/leaving a post, but that isn't a scroll or a
  // DOM mutation this script would otherwise see — a lightweight poll is simpler and
  // cheaper here than wiring a MutationObserver onto <title> for something that only
  // needs to be noticed within a second or so of it happening.
  setInterval(update, 500);
})();
