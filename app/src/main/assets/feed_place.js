// Back from a post, the feed is where it was. Facebook puts it back by itself, but has been seen
// to be 3-4 posts off. The post that was tapped is what is looked for: if it is on the page and
// not where it was, the page is moved, unless a finger is already on it.
(function () {
  if (window.__ffwFeedPlace) return;
  window.__ffwFeedPlace = true;

  var POSTS = '[data-tracking-duration-id]';
  var EVERY_MS = 150;
  // Facebook's own putting back may come a little after the feed itself.
  var FOR_MS = 1500;
  var tapped = null;
  var timer = null;

  function inView() { return !!window.__ffwFeedInView && window.__ffwFeedInView(); }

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

  function look() {
    if (!tapped.left) {
      tapped.left = !inView();
      return;
    }
    if (!tapped.back) {
      if (!inView()) return;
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
    if (!post) return;
    // A comment shown in a post is marked like one.
    for (var up = post.parentElement; up; up = up.parentElement) if (up.matches(POSTS)) post = up;
    var mark = window.__ffwPostMark(post);
    if (!mark) return;
    tapped = { mark: mark, top: post.getBoundingClientRect().top, left: false, back: 0 };
    if (!timer) timer = setInterval(look, EVERY_MS);
  }, true);

  window.addEventListener('touchstart', function () {
    if (tapped && tapped.left && inView()) stop();
  }, { capture: true, passive: true });
})();
