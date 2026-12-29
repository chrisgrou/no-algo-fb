// A tap on a video opens it in the app's own player instead of Facebook's.
//
// MARKUP NOTES (from on-device captures of m.facebook.com): a video is a
// [data-type="video"] with the address of a small file (360p) in data-video-url, and in
// data-extra, as JSON, a "dash_manifest" with all of its sizes (up to 720p) and its sound.
// Inside it are Facebook's own buttons, of which the one for the sound is left alone.
(function () {
  if (window.__ffwVideo) return;

  // The one last opened, for Facebook to play after all.
  var last = null;
  var letThrough = false;
  var playing = false;

  function wanted() {
    try { return window.NativeDisplay.getOwnPlayer(); } catch (e) { return false; }
  }

  function describe(video) {
    var extra = {};
    try { extra = JSON.parse(video.getAttribute('data-extra')) || {}; } catch (e) { /* the small one, then */ }
    var file = video.getAttribute('data-video-url') || '';
    var manifest = typeof extra.dash_manifest === 'string' ? extra.dash_manifest : '';
    return file || manifest ? JSON.stringify({ file: file, manifest: manifest }) : null;
  }

  // Facebook's own that were playing, to go on once the app's is closed.
  var paused = [];

  function quiet() {
    paused = [].filter.call(document.getElementsByTagName('video'), function (v) { return !v.paused; });
    paused.forEach(function (v) { v.pause(); });
  }

  window.addEventListener('click', function (e) {
    if (letThrough || !e.target.closest) return;
    var video = e.target.closest('[data-type="video"]');
    if (!video || e.target.closest('.sound') || video.getAttribute('data-is-live-streaming') === 'true') return;
    if (!wanted()) return;
    var about = describe(video);
    if (!about) return;
    try { if (!window.NativeMedia.onVideo(about)) return; } catch (err) { return; }
    e.preventDefault();
    e.stopImmediatePropagation();
    last = e.target;
    playing = true;
    quiet();
  }, true);

  // Two at once would be heard over each other.
  document.addEventListener('play', function (e) {
    if (playing) e.target.pause();
  }, true);

  window.__ffwVideo = {
    // For a reel opened from another app: its video at once, without a tap. The page's own
    // address says which, where there are more; false until it is there.
    openFirst: function () {
      // Asked again before the answer got back: once is all it may be opened.
      if (playing) return true;
      if (!wanted()) return false;
      var videos = [].slice.call(document.querySelectorAll('[data-type="video"]'));
      var video = videos.filter(function (v) {
        return location.pathname.indexOf('/' + v.getAttribute('data-video-id')) >= 0;
      })[0] || videos[0];
      var about = video && video.getAttribute('data-is-live-streaming') !== 'true' && describe(video);
      if (!about) return false;
      try { if (!window.NativeMedia.onVideo(about)) return false; } catch (err) { return false; }
      last = video;
      playing = true;
      quiet();
      return true;
    },
    closed: function () {
      playing = false;
      paused.forEach(function (v) {
        if (v.isConnected) v.play().catch(function () { /* the user can */ });
      });
      paused = [];
    },
    onFacebook: function () {
      playing = false;
      paused = [];
      if (!last || !last.isConnected) return;
      letThrough = true;
      try { last.click(); } finally { letThrough = false; }
    },
  };
})();
