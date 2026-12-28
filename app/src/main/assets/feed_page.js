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
})();
