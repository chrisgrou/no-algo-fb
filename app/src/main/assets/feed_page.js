// Whether the feed is what the page shows, for all the other scripts.
//
// Both signals are needed. Opening a comment's replies leaves the address as it was ("/")
// and changes the title; opening a post by its own address does the opposite. See
// feed_filter.js for the captures behind this.
(function () {
  if (window.__ffwIsFeedPage) return;

  // The chronological feed may go by another name, never captured so far: whatever title
  // it has until the first touch is taken to be the feed's.
  var chronological = /[?&]sk=h_chr\b/.test(location.search);
  var chronologicalTitle = null;
  var touched = false;
  window.addEventListener('touchstart', function () {
    if (!touched) isFeedPage();
    touched = true;
  }, { passive: true, capture: true });

  function isFeedPage() {
    if (location.pathname !== '/' && location.pathname !== '') return false;
    if (chronological && !touched && document.title) chronologicalTitle = document.title;
    return document.title === 'Facebook' || (!!chronologicalTitle && document.title === chronologicalTitle);
  }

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
