// Image saving, via Facebook's own "..." menu Save button: intercepts the click on the
// hidden download anchor Facebook's JS creates for it (see the comment where that
// listener is installed for how an on-device DOM capture found it and why intercepting
// the click, not the resulting download, is what actually works).
//
// A JS long-press-to-save used to live here too, but it could never reliably tell WHAT
// was being held: it fell back to "the most recently created image blob" whenever the
// point-based DOM search found nothing, so a long-press on anything — a Like button
// held for the reactions picker, say — saved a photo. Removed rather than kept as a
// guess; Facebook's own Save button is the supported path.
(function () {
  if (window.__ffwImageSaveInstalled) return;
  window.__ffwImageSaveInstalled = true;

  // Reported twice now as producing literally no feedback on either the long-press or
  // the "..." menu's Save button, even after both were given guaranteed-to-fire native
  // Toasts for every path including failure. That points at something upstream of any
  // of that code ever running — this script not installing, the touch never reaching
  // it, or setDownloadListener never firing at all — none of which a Toast from deep
  // inside this file could ever reveal. Logging into the same shared timeline
  // resume_guard.js already exposes through the debug dump (window.__ffwLog) means a
  // capture taken right after reproducing it shows what actually happened, or shows
  // this file never got this far at all, instead of guessing again.
  function log(msg) {
    if (window.__ffwLog) window.__ffwLog('image_save: ' + msg);
  }
  log('installed, NativeMedia=' + !!window.NativeMedia);

  // Every attempt at fetch()-ing a blob: URL back — even one intercepted at the exact
  // moment of the click, before the browser ever treated it as a download — failed
  // instantly with "Failed to fetch" on-device. That rules out a revocation race (there
  // was no time for one) and points at fetch() simply not being able to reach a blob:
  // URL at all in this WebView, regardless of timing. The actual fix: capture the real
  // JS Blob object Facebook's own code hands to URL.createObjectURL() at the moment it
  // does, keyed by the URL string it returns — then resolving a blob: URL later is a
  // plain map lookup and a FileReader read of an object already in hand, no network-ish
  // fetch involved at all. Patched as early as this script itself installs, long before
  // any user action could trigger Facebook's own Save flow, so nothing created after
  // this point is missed.
  var blobRegistry = {};
  var nativeCreateObjectURL = URL.createObjectURL;
  URL.createObjectURL = function (obj) {
    var url = nativeCreateObjectURL.call(URL, obj);
    try {
      blobRegistry[url] = obj;
      if (obj && typeof obj.type === 'string' && obj.type.indexOf('image/') === 0) {
        log('createObjectURL image blob, size=' + obj.size + ' type=' + obj.type + ' url=' + url.substring(0, 60));
      }
    } catch (e) {}
    return url;
  };

  // The image's own src isn't always a fetchable http(s) URL: an on-device test of the
  // "..." menu's own Save button (WebView.setDownloadListener, in MainActivity) failed
  // with "Expected URL scheme 'http' or 'https'" — the photo viewer had handed it a
  // blob: URL instead, which only means anything inside the page's own JS context that
  // created it (via URL.createObjectURL); no native HTTP client can dereference one.
  // Resolving it here, where that context still exists, and sending the actual bytes
  // as a data: URL is the only way to save it at all. http(s) URLs skip straight past
  // this and go to Kotlin as a plain URL — no reason to pull image bytes through this
  // page's JS and re-encode them as base64 when the native side can just fetch them
  // directly, and doing that always would multiply memory use for every save.
  // Every direct window.NativeMedia.xxx(...) call used to be logged as "sending"
  // *before* actually making the call — meaning the log would say success even if the
  // call itself threw or silently failed. An on-device trace confirmed exactly that
  // gap: "sending data url" logged every time, on both paths, yet zero corresponding
  // "native: ..." log lines ever appeared (MainActivity.logToJs's own side of this same
  // shared timeline) — the call into Kotlin was never actually landing, or landing and
  // failing before logToJs's own entry point, and nothing here could tell which apart.
  // Now wrapped so the log reflects what actually happened, not just what was
  // attempted — a JS-side exception calling into the bridge (argument size, a missing
  // method, …) will show up here even if it also derails everything downstream of it.
  function callNativeMedia(method, arg) {
    if (!window.NativeMedia) {
      log('NativeMedia missing, cannot call ' + method);
      return;
    }
    try {
      window.NativeMedia[method](arg);
      log('NativeMedia.' + method + ' call returned normally, argLength=' + (arg ? arg.length : 0));
    } catch (e) {
      log('NativeMedia.' + method + ' threw: ' + (e && (e.message || String(e))));
    }
  }

  function readBlobAndSend(blob) {
    log('reading blob, size=' + blob.size + ' type=' + blob.type);
    var reader = new FileReader();
    reader.onloadend = function () {
      // reader.result is itself a data: URL ("data:image/jpeg;base64,...."), already
      // exactly what MediaDownloader.saveImageDataUrl expects.
      callNativeMedia('onImageDataUrl', reader.result ? String(reader.result) : '');
    };
    reader.onerror = function () {
      callNativeMedia('onImageResolveFailed', 'FileReader error');
    };
    reader.readAsDataURL(blob);
  }

  // The registry (see its own comment above) is checked first: every on-device trace
  // of fetch()-ing a blob: URL back failed instantly, timing-race or not, so that's now
  // only a fallback for the (should be rare) case of a blob: URL this page created
  // before this script got a chance to patch URL.createObjectURL. A first version had
  // no failure reporting at all here — fetch() rejecting just silently did nothing,
  // indistinguishable from this function never having run in the first place. Now it
  // always tells the native side one way or the other.
  function resolveAndSend(url) {
    log('resolveAndSend ' + url.substring(0, 60) + ' inRegistry=' + (url in blobRegistry));
    var cached = blobRegistry[url];
    if (cached) {
      readBlobAndSend(cached);
      return;
    }
    fetch(url)
      .then(function (res) { return res.blob(); })
      .then(readBlobAndSend)
      .catch(function (err) {
        var reason = String((err && err.message) || err);
        log('resolveAndSend fetch failed: ' + reason);
        callNativeMedia('onImageResolveFailed', reason);
      });
  }

  // Exposed for MainActivity's setDownloadListener to call into as a last-resort catch
  // — see the click interceptor below for why it's no longer the primary path.
  window.__ffwResolveImageForSave = resolveAndSend;

  // The actual fix for the "..." menu's Save button: an on-device capture of the live
  // DOM, taken while its own menu was still open, found exactly how Facebook triggers
  // it — a hidden anchor it creates on demand: <a style="display:none" download="…"
  // href="blob:…"></a>, presumably clicked programmatically (anchor.click()) to start
  // the browser's native download. By the time WebView's onDownloadStart notices that
  // and this page's own JS gets asked (via __ffwResolveImageForSave above) to fetch
  // the same blob: URL again, it's already unusable — every on-device trace failed in
  // 2-3ms, far too fast to be a real timing race, pointing at WebView releasing
  // whatever let a fresh fetch() resolve it as soon as it hands the URL off to its own
  // download pipeline. A synthetic click still dispatches as a real, trusted click
  // event through the normal DOM flow, so catching it here — before the browser ever
  // treats it as a download at all — reaches the blob while it's still definitely
  // good, and preventDefault() stops the native download from starting a second,
  // doomed attempt via setDownloadListener.
  document.addEventListener('click', function (e) {
    var target = e.target;
    if (!target || target.tagName !== 'A' || !target.hasAttribute('download')) return;
    var href = target.getAttribute('href') || '';
    if (href.indexOf('blob:') !== 0 && href.indexOf('data:') !== 0) return;
    log('intercepted download anchor click: ' + href.substring(0, 60));
    e.preventDefault();
    e.stopPropagation();
    resolveAndSend(href);
  }, true);
})();
