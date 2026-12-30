// Back from a post, the feed is where it was. Facebook puts it back by itself, but has been seen
// to be 3-4 posts off. The post that was tapped is what is looked for: if it is on the page and
// not where it was, the page is moved, unless a finger is already on it.
//
// The other way too: a post opened a second time was seen to come up at its comments, where it
// had been left. It is opened at its top, unless it was the comments that were tapped.
//
// And some don't come up a second time at all: Facebook draws the post anew in the feed, and
// from then on a tap on it only adds a step to the history ("/" again). Seen on a phone, in
// the dump's log of taps. The address it had the first time is kept, and when a tap comes to
// nothing the app opens that, over the feed.
(function () {
  if (window.__ffwFeedPlace) return;
  window.__ffwFeedPlace = true;

  var POSTS = '[data-tracking-duration-id]';
  var EVERY_MS = 150;
  // Facebook's own putting back may come a little after the feed itself.
  var FOR_MS = 1500;
  var TOP_MS = 2000;
  // A tap that opens a post takes the feed away at once.
  var LEFT_MS = 3000;
  var COMMENTS = '[role="button"][aria-label^="Comment"],[role="button"][aria-label*="to see comments"]';
  // Facebook's own took under 0.7 s where it was seen to work.
  var NOTHING_MS = 1300;
  var POST_PATH = /^\/(story\.php|permalink\.php|groups\/[^/]+\/(posts|permalink)\/|[^/]+\/posts\/)/;
  var addresses = new Map();
  var waiting = null;
  var tapped = null;
  var timer = null;

  function inView() { return !!window.__ffwFeedInView && window.__ffwFeedInView(); }

  // A reaction's popup takes the feed away too, without going anywhere.
  function elsewhere() { return location.pathname !== '/' && location.pathname !== ''; }

  function find() {
    var posts = document.querySelectorAll(POSTS);
    for (var i = 0; i < posts.length; i++) {
      if (posts[i].getClientRects().length && window.__ffwPostMark(posts[i]) === tapped.mark) return posts[i];
    }
    return null;
  }

  function stop() {
    clearInterval(timer);
    timer = tapped = null;
  }

  // Whose it is and what it says; nothing for a post with too little to tell it by.
  function keyOf(post, mark) {
    var link = post.querySelector('[role="link"]');
    var name = link ? link.textContent.trim() : '';
    return mark.length < 20 || mark.trim() === name ? null : name + '|' + mark;
  }

  function remember() {
    if (tapped.known || !tapped.key || !POST_PATH.test(location.pathname)) return;
    tapped.known = true;
    var had = addresses.get(tapped.key);
    var post = new URLSearchParams(location.search).get('story_fbid') || location.pathname;
    // Two posts that read the same can't be told apart.
    if (had === undefined) addresses.set(tapped.key, { post: post, url: location.href });
    else if (had && had.post !== post) addresses.set(tapped.key, null);
  }

  function openIfNothingDoes(post, target, key) {
    var known = key && addresses.get(key);
    if (!known || waiting || !window.NativeDress || !window.NativeDress.openPost) return;
    var on = target.closest('[data-action-id]');
    // Its words, its heading or its comments: the rest leads elsewhere.
    if (!on || !(target.closest(COMMENTS) || (!on.getAttribute('role') && on.textContent.trim()))) return;
    var y = window.scrollY;
    var height = post.getBoundingClientRect().height;
    waiting = setTimeout(function () {
      waiting = null;
      if (!inView() || document.hidden || Math.abs(window.scrollY - y) > 100) return;
      if (document.querySelector('[role="dialog"]')) return;
      // "See more" only made it longer.
      if (post.isConnected && Math.abs(post.getBoundingClientRect().height - height) > 10) return;
      if (window.__ffwLog) window.__ffwLog('that post opened nothing, opened by its address');
      stop();
      window.NativeDress.openPost(known.url);
    }, NOTHING_MS);
  }

  function atTop() {
    if (!tapped || !tapped.top0 || inView() || !elsewhere()) return;
    // The feed may still be what is drawn, under the post's address.
    if (tapped.el.isConnected && tapped.el.getClientRects().length) return;
    if (!tapped.opened) tapped.opened = Date.now();
    if (Date.now() - tapped.opened > TOP_MS) {
      tapped.top0 = false;
      return;
    }
    if (window.scrollY < 40) return;
    if (window.__ffwLog) window.__ffwLog('post opened ' + Math.round(window.scrollY) + 'px down, moved to its top');
    window.scrollTo(0, 0);
  }

  function look() {
    atTop();
    if (!tapped.left) {
      // Still here: whatever takes the feed away later is not this tap's doing.
      if (inView()) {
        if (Date.now() - tapped.at > LEFT_MS) stop();
        return;
      }
      tapped.left = true;
      // Something did open, even if it is left again at once.
      clearTimeout(waiting);
      waiting = null;
      return;
    }
    if (!tapped.back) {
      if (!inView()) {
        if (elsewhere()) tapped.away = true;
        return remember();
      }
      // Only a popup over the feed: nothing to put back.
      if (!tapped.away) return stop();
      tapped.back = Date.now();
    }
    if (Date.now() - tapped.back > FOR_MS) return stop();
    var post = find();
    if (!post) return;
    var off = Math.round(post.getBoundingClientRect().top - tapped.top);
    if (Math.abs(off) < 40) return;
    window.scrollBy(0, off);
    if (window.__ffwLog) window.__ffwLog('feed was ' + off + 'px off, moved back');
  }

  window.addEventListener('click', function (e) {
    if (!e.isTrusted || !e.target.closest || !window.__ffwPostMark || !inView()) return;
    var post = e.target.closest(POSTS);
    // Any tap on the feed is the end of what the one before was about.
    if (tapped) stop();
    if (!post) return;
    // A comment shown in a post is marked like one.
    var comments = !!e.target.closest(COMMENTS);
    for (var up = post.parentElement; up; up = up.parentElement) {
      if (!up.matches(POSTS)) continue;
      post = up;
      comments = true;
    }
    var mark = window.__ffwPostMark(post);
    if (!mark) return;
    var key = keyOf(post, mark);
    openIfNothingDoes(post, e.target, key);
    tapped = { mark: mark, top: post.getBoundingClientRect().top, left: false, back: 0, away: false, at: Date.now(),
      el: post, top0: !comments, opened: 0, key: key, known: false };
    if (!timer) timer = setInterval(look, EVERY_MS);
  }, true);

  window.addEventListener('touchstart', function () {
    if (!tapped) return;
    if (tapped.opened) tapped.top0 = false;
    if (tapped.left && inView()) stop();
  }, { capture: true, passive: true });

  // Before the frame is drawn, so that the comments aren't seen first.
  window.addEventListener('scroll', atTop, { capture: true, passive: true });
})();
