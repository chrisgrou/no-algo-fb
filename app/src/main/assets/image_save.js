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
    try {
      blobRegistry[url] = obj;
      blobOrder.push(url);
      while (blobOrder.length > MAX_BLOBS) delete blobRegistry[blobOrder.shift()];
    } catch (e) {}
    return url;
  };

  function callNativeMedia(method, arg) {
    try {
      if (window.NativeMedia) window.NativeMedia[method](arg);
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

  // Called from MainActivity's setDownloadListener, for a blob:/data: download that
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
