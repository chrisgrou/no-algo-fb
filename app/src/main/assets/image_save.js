// Image saving via Facebook's own "..." menu Save button.
//
// Facebook implements Save by creating a hidden <a download href="blob:..."> and
// clicking it programmatically. In this WebView a blob: URL can't be fetched back
// (fetch() fails instantly, even at click time), and no native HTTP client can read
// one at all. So: capture the real Blob object when Facebook calls
// URL.createObjectURL(), intercept the download-anchor click before WebView turns it
// into a download, read the Blob here and hand the bytes to Kotlin as a data: URL.
(function () {
  if (window.__ffwImageSaveInstalled) return;
  window.__ffwImageSaveInstalled = true;

  // Only the most recent blobs are kept: Facebook creates one per image it shows, and
  // holding every one of them for the whole session would keep all their bytes alive.
  // The Save button's blob is created right before its click, so it's always recent.
  var MAX_BLOBS = 20;
  var blobRegistry = {};
  var blobOrder = [];
  var nativeCreateObjectURL = URL.createObjectURL;
  URL.createObjectURL = function (obj) {
    var url = nativeCreateObjectURL.call(URL, obj);
    noteArrival(obj);
    try {
      blobRegistry[url] = obj;
      blobOrder.push(url);
      while (blobOrder.length > MAX_BLOBS) delete blobRegistry[blobOrder.shift()];
    } catch (e) {}
    return url;
  };

  // Facebook only starts getting the image once "Save" is pressed in its menu, and shows
  // nothing meanwhile. The app says that it heard, and how long each step took goes to the
  // debug dump, with the size of what came next to what was on the screen.
  var askedAt = 0;

  function log(text) {
    if (window.__ffwLog) window.__ffwLog('save: ' + text);
  }

  function isPhotoMenuSave(target) {
    var row = target.closest && target.closest('[role="button"],[role="menuitem"],[data-action-id],a');
    // Icons are letters of a font of Facebook's, outside the alphabet.
    if (!row || row.textContent.replace(/[^\x20-\x7e]/g, '').trim() !== 'Save') return false;
    var menu = row;
    for (var i = 0; i < 5 && menu.parentElement; i++) {
      menu = menu.parentElement;
      // Longer than a menu: the page around it.
      if (menu.textContent.length > 200) return false;
      if (/report photo/i.test(menu.textContent)) return true;
    }
    return false;
  }

  document.addEventListener('click', function (e) {
    if (!isPhotoMenuSave(e.target)) return;
    askedAt = Date.now();
    var shown = [].filter.call(document.images, function (i) {
      var r = i.getBoundingClientRect();
      return r.width > window.innerWidth * 0.45 && r.bottom > 0 && r.top < window.innerHeight;
    }).pop();
    log('asked, on screen ' + (shown ? shown.naturalWidth + 'x' + shown.naturalHeight : 'none'));
    callNativeMedia('onImageAsked');
  }, true);

  function noteArrival(blob) {
    if (!askedAt || Date.now() - askedAt > 60000 || !/^image\//.test((blob && blob.type) || '')) return;
    var asked = askedAt;
    askedAt = 0;
    log('image after ' + (Date.now() - asked) + 'ms, ' + blob.type + ' ' + blob.size + ' bytes');
    try {
      var origin = performance.timeOrigin;
      performance.getEntriesByType('resource').forEach(function (r) {
        if (origin + r.startTime < asked - 50) return;
        log('  ' + r.initiatorType + ' ' + r.name.split('?')[0].slice(0, 70) + ' at ' +
          Math.round(origin + r.startTime - asked) + 'ms for ' + Math.round(r.duration) + 'ms');
      });
      createImageBitmap(blob).then(function (b) { log('image is ' + b.width + 'x' + b.height); }, function () {});
    } catch (e) { /* only for the log */ }
  }

  function callNativeMedia(method, arg) {
    try {
      // The bridge finds a method by how many arguments it is given.
      if (window.NativeMedia) arg === undefined ? window.NativeMedia[method]() : window.NativeMedia[method](arg);
    } catch (e) {}
  }

  function readBlobAndSend(blob) {
    var reader = new FileReader();
    reader.onloadend = function () {
      callNativeMedia('onImageDataUrl', reader.result ? String(reader.result) : '');
    };
    reader.onerror = function () {
      callNativeMedia('onImageResolveFailed', 'FileReader error');
    };
    reader.readAsDataURL(blob);
  }

  // fetch() is only a fallback for a blob created before this script patched
  // createObjectURL (or one already evicted above) — on-device it has never worked.
  function resolveAndSend(url) {
    var cached = blobRegistry[url];
    if (cached) {
      readBlobAndSend(cached);
      return;
    }
    fetch(url)
      .then(function (res) { return res.blob(); })
      .then(readBlobAndSend)
      .catch(function (err) {
        callNativeMedia('onImageResolveFailed', String((err && err.message) || err));
      });
  }

  // Called from FeedActivity's setDownloadListener, for a blob:/data: download that
  // somehow got past the click interceptor below.
  window.__ffwResolveImageForSave = resolveAndSend;

  // Capture phase, so this runs before WebView treats the click as a download;
  // preventDefault() stops that download (and setDownloadListener) from also firing.
  document.addEventListener('click', function (e) {
    var target = e.target;
    if (!target || target.tagName !== 'A' || !target.hasAttribute('download')) return;
    var href = target.getAttribute('href') || '';
    if (href.indexOf('blob:') !== 0 && href.indexOf('data:') !== 0) return;
    e.preventDefault();
    e.stopPropagation();
    resolveAndSend(href);
  }, true);
})();
