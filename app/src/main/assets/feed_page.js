// Whether the feed is what the page shows, for all the other scripts.
//
// Both signals are needed. Opening a comment's replies leaves the address as it was ("/")
// and changes the title; opening a post by its own address does the opposite. See
// feed_filter.js for the captures behind this.
(function () {
  if (window.__ffwIsFeedPage) return;

  // And neither is enough after a reaction to a reply: the page of the replies then has the
  // feed's title and its address for a moment, in which the filter took replies for posts of
  // sources not wanted. A comment is marked as a post is, and has a menu that no post has
  // (true of every capture there is).
  function isComment(el) {
    var menu = el.querySelector('[aria-label^="Comment menu"]');
    return !!menu && menu.closest('[data-tracking-duration-id]') === el;
  }

  function isFeedPage() {
    if (document.title !== 'Facebook' || (location.pathname !== '/' && location.pathname !== '')) return false;
    var first = document.querySelector('[data-tracking-duration-id]');
    return !first || !isComment(first);
  }

  window.__ffwIsComment = isComment;

  window.__ffwIsFeedPage = isFeedPage;

  // Opening a post or its comments can keep both the title and the address, and leave the
  // feed underneath, scrolled as it was. So whether the feed is what is seen right now
  // takes more: the feed in the middle of the screen, and nobody writing.
  function feedIsOnScreen() {
    // Worked out by dress.js while it is at work.
    if (typeof window.__ffwFeedShown === 'boolean') return window.__ffwFeedShown;
    var sc = document.querySelector('[data-type="vscroller"]');
    if (!sc) return true;
    var el = document.elementFromPoint(window.innerWidth / 2, window.innerHeight / 2);
    // Nothing but background there: past the end of the feed.
    return !el || el === document.body || el === document.documentElement || sc.contains(el) || el.contains(sc);
  }

  // A page much shorter than it has been at this width has the keyboard under it.
  var tallest = 0;
  var width = 0;
  function isTyping() {
    if (window.innerWidth !== width) {
      width = window.innerWidth;
      tallest = 0;
    }
    tallest = Math.max(tallest, window.innerHeight);
    if (window.innerHeight < tallest * 0.75) return true;
    var a = document.activeElement;
    return !!a && (a.tagName === 'INPUT' || a.tagName === 'TEXTAREA' || a.isContentEditable === true);
  }

  // For the buttons that belong to the feed alone.
  window.__ffwFeedInView = function () {
    return isFeedPage() && !isTyping() && feedIsOnScreen();
  };
})();
