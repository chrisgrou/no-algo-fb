// Feed filtering (Feature 1). Injected by FbWebViewClient.onPageFinished on every
// page load. Hides feed posts whose SOURCE — the group or page the post appears from,
// not whoever wrote it — isn't in the user's allow-list.
//
// WHAT COUNTS AS THE SOURCE: in a group post the header reads "<Group>" on the first
// line and the individual poster ("Marshall Evans", "Anonymous participant") on the
// second. The user follows groups and pages, not people, so the first line is what
// the allow-list is matched against. Earlier versions derived the name from the
// avatar's aria-label, which on group posts names the person — that is why whitelisted
// groups kept disappearing while their posts' authors were never in the list.
//
// MARKUP NOTES (from on-device captures of m.facebook.com's "Mbasic Lite" markup,
// which has no semantic HTML — everything is a generically-classed div in a component
// tree keyed by data-mcomponent/data-comp-id):
//   - A whole post/ad is wrapped in an element carrying data-tracking-duration-id,
//     whose height covers header AND body (e.g. 916px = 63px header + 389px body +
//     footer). This is the thing to hide.
//   - The source name is the first [role="link"] in the post: the group or page name.
//   - Some avatars carry data-testid="post-profile-image-<n>", but group posts and
//     some ad formats do not. An on-device capture found 57 post containers against
//     only 32 such avatars, and the ~25 posts with no matching avatar were exactly
//     the ones that kept getting through: anchoring the scan on avatars never looked
//     at them. So the scan iterates post containers, and the avatar is only a
//     fallback source of the name.
//
// Hiding the header alone was what produced the reported "blank gaps above and below
// posts": the header collapsed, the body kept painting. Hiding the tracking-duration
// container takes the whole card.
(function () {
  if (window.__ffwInstalled) {
    window.__ffwRefreshAllowed && window.__ffwRefreshAllowed();
    return;
  }
  window.__ffwInstalled = true;

  var AVATAR_SELECTOR = '[data-testid^="post-profile-image-"]';
  var POST_SELECTOR = '[data-tracking-duration-id]';
  var SCROLLER_SELECTOR = '[data-type="vscroller"]';
  var LINK_SELECTOR = '[role="link"]';
  var NAME_SUFFIX = / Profile Picture$/;
  var HIDDEN_ATTR = 'data-ffw-hidden';
  // Separate from HIDDEN_ATTR because gap marks are recomputed from scratch on every
  // pass: an empty band can fill with lazy-loaded content later and must come back.
  var GAP_ATTR = 'data-ffw-gap';
  // Same recompute-every-pass lifecycle: the thin separator before a hidden post.
  var SEP_ATTR = 'data-ffw-sep';
  // A post already decided doesn't need re-deciding on every scroll-triggered pass —
  // only on a full re-check (the allow-list changed). Infinite scroll on a long feed
  // was re-running sourceNameFor/hide/collapse over every earlier post on every batch
  // of newly-loaded content, each involving getBoundingClientRect (forces layout) and
  // DOM queries; on a 100+ post feed that repeated, compounding cost is what made pull-
  // to-refresh and opening a post feel like they'd hung.
  var DECIDED_ATTR = 'data-ffw-decided';
  // A scroller child already confirmed to render real content: skips collapseGaps'
  // isVisuallyEmpty check (itself a layout read plus a media query) on every pass for
  // the bulk of the feed, which never becomes empty once it has rendered.
  var HAS_CONTENT_ATTR = 'data-ffw-has-content';

  if (!document.getElementById('ffw-style')) {
    var style = document.createElement('style');
    style.id = 'ffw-style';
    style.textContent =
      '[' + HIDDEN_ATTR + '="1"],[' + GAP_ATTR + '="1"],[' + SEP_ATTR + '="1"]{display:none !important;}' +
      // The end of the feed, see markEnd().
      '[data-ffw-more]{display:none !important;}' +
      '[data-ffw-end]{position:relative !important;margin-bottom:var(--ffw-room) !important;}' +
      '[data-ffw-end] *{visibility:hidden !important;}' +
      '[data-ffw-end]::after{content:"Τέλος";position:absolute;left:0;right:0;top:0;text-align:center;' +
      'font:14px/21px sans-serif;color:#8a8d91;}';
    (document.head || document.documentElement).appendChild(style);
  }

  // Restricts filtering to the main feed. Without this, opening a single post ran the
  // exact same scan over it — and a post permalink page's own comments/replies also
  // carry data-tracking-duration-id, so each comment was read as if it were a feed
  // post: its first [role="link"] is the commenter's own name, never a group/page in
  // the allow-list, so comments started getting hidden and their wrappers collapsed —
  // the reported blank gaps below comments on a post's own page. Filtering by
  // source only makes sense on the feed itself; a post the user deliberately opened
  // (and its comments) should never be touched.
  //
  // Checks BOTH document.title and location.pathname — neither alone is reliable, and
  // each catches a case the other misses. An on-device capture of the "Replies"
  // screen (opening a comment's own replies) showed pathname staying "/", the same as
  // the main feed, while document.title changed to "Replies" — title alone was
  // originally enough to tell that case apart. But a second capture, this time of a
  // post opened as its own permalink page (story.php, its comments visible below it),
  // showed the *opposite* mismatch: document.title stayed exactly "Facebook" (the
  // feed's own value) while location.pathname changed to "/story.php" — title alone
  // was NOT enough there, and the guard let filtering run on that page's comments,
  // hiding real commenters ("Mark Turchyn", "Matthew Olan", ...) as if they were feed
  // posts, since a commenter's own name is never in the group/page allow-list. This
  // client evidently pushes "screens" via more than one mechanism (WebLitePipe's own
  // screenID/topScreenURI concept for some transitions, a real navigation/URL change
  // for others), so only requiring both signals to agree correctly excludes every
  // screen seen doing either kind of transition.
  function isFeedPage() {
    return window.__ffwIsFeedPage();
  }

  function getAllowed() {
    try {
      return new Set(JSON.parse(window.NativeFilter.getAllowedAuthorsJson()));
    } catch (e) {
      return new Set();
    }
  }

  // Feature 1's own on/off switch (Settings → Βελτιώσεις → "Ενεργοποίηση
  // φιλτραρίσματος"), separate from the allow-list itself — off means every post
  // shows, the same as an empty list already did, but reachable without clearing it.
  function filteringEnabled() {
    try {
      return !window.NativeDisplay || window.NativeDisplay.getFilteringEnabled() !== false;
    } catch (e) {
      return true;
    }
  }

  var allowed = getAllowed();

  // Collapses internal whitespace/newlines to a single space. A long source name that
  // wraps onto a second line in the DOM has a literal newline in its textContent (e.g.
  // "Parkside Greek Club - Εργαλεία και\nκατασκευές"), which .trim() alone leaves in
  // place — the allow-list entry the user typed never had that newline, so the two
  // never matched and the post was judged wrong regardless of what was typed.
  function normalizeName(text) {
    return text.replace(/\s+/g, ' ').trim();
  }

  // The group/page the post comes from. The first link in the post header is that
  // source; the avatar's aria-label is only a fallback for shapes with no link.
  //
  // A group post is the exception: its header's first role="link" is the poster's own
  // name, and the group is only a role="button" (aria-label "<group> group profile
  // picture", plus a second button labelled with the bare group name). An on-device
  // capture showed every post from an allow-listed group ("Home Assistant", "Tesla Fans
  // Greece", ...) judged by its poster's name instead and hidden, leaving the feed
  // nearly empty — so that label is checked first.
  var GROUP_PICTURE_SUFFIX = ' group profile picture';

  function sourceNameFor(post) {
    var groupPicture = post.querySelector('[aria-label$="' + GROUP_PICTURE_SUFFIX + '"]');
    if (groupPicture) {
      var label = groupPicture.getAttribute('aria-label') || '';
      var group = normalizeName(label.slice(0, label.length - GROUP_PICTURE_SUFFIX.length));
      if (group) return group;
    }
    var link = post.querySelector(LINK_SELECTOR);
    if (link) {
      // Facebook's "Feeds" (the chronological one) writes "person ► group" instead.
      var arrow = link.nextSibling;
      if (arrow && arrow.nextSibling && /^[►▶▸]$/.test((arrow.textContent || '').trim())) {
        var into = normalizeName(arrow.nextSibling.textContent || '');
        if (into) return into;
      }
      var text = normalizeName(link.textContent || '');
      if (text) return text;
    }
    var avatar = post.querySelector(AVATAR_SELECTOR);
    if (!avatar) return null;
    var label = avatar.getAttribute('aria-label') || '';
    var name = normalizeName(label.replace(NAME_SUFFIX, ''));
    return name && name !== normalizeName(label) ? name : null;
  }

  function occupiesSpace(el) {
    var rect = el.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0;
  }

  // Whether an element currently shows nothing: no rendered text (innerText already
  // ignores display:none subtrees) and no media still taking up space.
  function isVisuallyEmpty(el) {
    if ((el.innerText || '').trim().length > 0) return false;
    var media = el.querySelectorAll('img,video,canvas,svg');
    for (var i = 0; i < media.length; i++) {
      if (occupiesSpace(media[i])) return false;
    }
    return true;
  }

  // Collapses the wrappers left behind around a hidden post. Restricting this to
  // single-child wrappers wasn't enough — gaps survived — so the test is now what the
  // wrapper actually shows: an ancestor that renders nothing is one whose height is
  // pure empty space, whatever its child count. An ancestor still holding a visible
  // post has text, so the climb stops there, and it never passes the scroller.
  function collapseEmptyAncestors(post, scroller) {
    var node = post;
    var guard = 0;
    while (guard++ < 12) {
      var parent = node.parentElement;
      if (!parent || parent === scroller || parent === document.body) break;
      if (!isVisuallyEmpty(parent)) break;
      parent.setAttribute(HIDDEN_ATTR, '1');
      node = parent;
    }
  }

  // Mirror of [hide]: clears the post's mark and any wrapper marks above it, so a
  // source added to the allow-list later isn't left buried under a hidden wrapper.
  function unhide(post, scroller) {
    post.removeAttribute(HIDDEN_ATTR);

    var node = post;
    var guard = 0;
    while (guard++ < 10) {
      var parent = node.parentElement;
      if (!parent || parent === scroller || parent === document.body) break;
      if (!parent.hasAttribute(HIDDEN_ATTR)) break;
      parent.removeAttribute(HIDDEN_ATTR);
      node = parent;
    }
  }

  // Collapses empty bands sitting directly in the feed. These aren't ancestors of the
  // posts we hid — measuring showed two of them surviving the ancestor cleanup — but
  // siblings of them: spacers the framework sized for content that is no longer shown.
  //
  // A marked band is looked at again whenever something in it changed, so one that later
  // fills with lazy-loaded content reappears instead of staying collapsed forever. Not on
  // every pass: taking marks off and putting them back makes the browser lay out the page
  // twice for each batch of posts, which was measurable as stutter. Only direct
  // children of the scroller are considered: that is the granularity of a band between
  // posts, and going deeper risks collapsing deliberate spacing inside a visible post.
  var gapContents = new WeakMap();

  // Enough to notice a change, without asking for a layout. Pictures count as loaded or not.
  function contentsOf(el) {
    var images = el.querySelectorAll('img,video');
    var loaded = 0;
    for (var i = 0; i < images.length; i++) if (images[i].complete !== false && images[i].naturalWidth !== 0) loaded++;
    return el.querySelectorAll('*').length + '/' + el.textContent.length + '/' + loaded;
  }

  function collapseGaps(scroller) {
    if (!scroller) return 0;

    var collapsed = 0;
    var end = loaderStart(scroller);
    for (var j = 0; j < end; j++) {
      var child = scroller.children[j];
      if (child.hasAttribute(HIDDEN_ATTR) || child.hasAttribute(HAS_CONTENT_ATTR)) continue;
      if (child.hasAttribute(GAP_ATTR)) {
        if (gapContents.get(child) === contentsOf(child)) { collapsed++; continue; }
        child.removeAttribute(GAP_ATTR);
      }
      if (child.getBoundingClientRect().height < 40) continue;
      if (!isVisuallyEmpty(child)) {
        // Real content doesn't later become empty, so this child never needs
        // re-checking again — the expensive part of every subsequent pass.
        child.setAttribute(HAS_CONTENT_ATTR, '1');
        continue;
      }
      child.setAttribute(GAP_ATTR, '1');
      gapContents.set(child, contentsOf(child));
      collapsed++;
    }
    return collapsed;
  }

  // Every post is preceded by a thin separator (an on-device capture: a 1px element with
  // margin-top:2px, a sibling of the post container) that stays behind when the post is
  // hidden. Individually it is ~3px, but a feed that hides most of its posts stacks them
  // — a run of ~17 hidden posts left a ~50px black band between two visible ones. Hides
  // the separator in front of each hidden post (or hidden wrapper); worked out on every
  // pass so unhiding a post brings its separator back, but only what differs is touched.
  function collapseSeparators() {
    var wanted = new Set();
    var hidden = document.querySelectorAll('[' + HIDDEN_ATTR + '="1"]');
    for (var j = 0; j < hidden.length; j++) {
      var el = hidden[j];
      if (el.parentElement && el.parentElement.hasAttribute(HIDDEN_ATTR)) continue;
      var prev = el.previousElementSibling;
      if (!prev || prev.hasAttribute(HIDDEN_ATTR)) continue;
      if (prev.textContent.trim() !== '') continue;
      if (!prev.hasAttribute(SEP_ATTR) && prev.getBoundingClientRect().height > 8) continue;
      wanted.add(prev);
    }
    var marked = document.querySelectorAll('[' + SEP_ATTR + '="1"]');
    for (var i = 0; i < marked.length; i++) {
      if (!wanted.has(marked[i])) marked[i].removeAttribute(SEP_ATTR);
    }
    wanted.forEach(function (sep) {
      if (!sep.hasAttribute(SEP_ATTR)) sep.setAttribute(SEP_ATTR, '1');
    });
  }

  // Facebook can send one post twice: on a new load the first comes by itself, at once, and
  // then again among the rest (seen in a capture: the same words, picture, time and counts,
  // first and third). The one that came later is hidden, in every view.
  var firsts = new Map();
  var twins = new Map();

  // Whose it is, all that it says and its own pictures. Null where there is too little to tell.
  // The first row is left out for its time, the last for its counts.
  function keyOf(post, name) {
    var rows = post.children;
    if (rows.length < 3) return null;
    var text = '';
    var pictures = [];
    for (var i = 1; i < rows.length - 1; i++) {
      text += rows[i].textContent;
      var imgs = rows[i].querySelectorAll('img');
      for (var j = 0; j < imgs.length; j++) {
        var src = (imgs[j].getAttribute('src') || '').split('?')[0];
        if (src.indexOf('scontent') >= 0) pictures.push(src.slice(src.lastIndexOf('/') + 1));
      }
    }
    text = text.replace(/See (more|less)\s*$/, '').replace(/\s+/g, ' ').trim();
    if (text.length < 40) return null;
    return name + '|' + text + '|' + pictures.join();
  }

  function firstOf(post, name) {
    var key = keyOf(post, name);
    var first = key && firsts.get(key);
    // Facebook uses its elements again, so it is asked anew what it says.
    return first && first !== post && first.isConnected && !first.hasAttribute(HIDDEN_ATTR) &&
      keyOf(first, name) === key ? first : null;
  }

  // The first may be taken away, as when a post is drawn anew: then the other is the one.
  function checkTwins() {
    twins.forEach(function (first, post) {
      if (post.isConnected && first.isConnected && !first.hasAttribute(HIDDEN_ATTR)) return;
      twins.delete(post);
      post.removeAttribute(DECIDED_ATTR);
      unhide(post, post.closest(SCROLLER_SELECTOR));
    });
  }

  // force=true (only from __ffwRefreshAllowed) re-decides every post, since a changed
  // allow-list can flip a decision already marked DECIDED_ATTR. Everything else — new
  // content streaming in from a scroll or pull-to-refresh — only has new posts to
  // decide; the rest already carry their mark from a previous pass and are skipped
  // outright, without even reading their source name.
  // Facebook says in so many words when there is nothing more: "No more posts to fetch", under
  // an "Add friends to see more" block (on-device capture). Asking for more after that only
  // moves the page about. So the block goes, the words become a quiet "Τέλος" with room under
  // it for the button to the top, and nothing more is asked for.
  var ended = false;

  function markEnd() {
    var scroller = document.querySelector(SCROLLER_SELECTOR);
    var rows = [];
    for (var i = scroller ? loaderStart(scroller) : 0; scroller && i < scroller.children.length; i++) rows.push(scroller.children[i]);
    var end = rows.filter(function (row) { return row.textContent.trim() === 'No more posts to fetch'; })[0];
    ended = !!end;
    // Facebook uses its elements again, so what was marked before is looked at anew.
    document.querySelectorAll('[data-ffw-end],[data-ffw-more]').forEach(function (el) {
      if (el !== end && (!end || rows.indexOf(el) < 0)) {
        el.removeAttribute('data-ffw-end');
        el.removeAttribute('data-ffw-more');
      }
    });
    if (!end) return;
    var size = 48;
    try { size = window.NativeDisplay.getButtonSize() || size; } catch (e) { /* the default */ }
    // The button stands 48 above the bottom edge.
    end.style.setProperty('--ffw-room', (size + 64) + 'px');
    end.setAttribute('data-ffw-end', '1');
    rows.forEach(function (row) {
      if (row.querySelector('[role="button"][aria-label="Find friends"]')) row.setAttribute('data-ffw-more', '1');
    });
  }

  function applyFilter(force) {
    if (!isFeedPage()) return;
    if (force) firsts.clear();
    checkTwins();
    var posts = document.querySelectorAll(POST_SELECTOR);
    var considered = 0;
    var resolved = 0;
    var hiddenCount = 0;
    var verifiedHidden = 0;
    var unresolvedVisible = 0;
    var hiddenPosts = [];
    var scroller = null;

    // Pass 1 — decide undecided posts. The wrapper cleanup has to wait until this is
    // done, since a wrapper holding two unwanted posts only reads as empty once both
    // are marked.
    for (var i = 0; i < posts.length; i++) {
      var post = posts[i];
      // Nested container (a shared/quoted post inside another): the outermost one
      // decides for the whole card.
      if (post.parentElement && post.parentElement.closest(POST_SELECTOR)) continue;
      if (!scroller) scroller = post.closest(SCROLLER_SELECTOR);
      if (!force && post.hasAttribute(DECIDED_ATTR)) continue;
      if (window.__ffwIsComment(post)) continue;
      considered++;

      var name = sourceNameFor(post);
      // Unknown source: leave visible rather than hide content on a shape we didn't
      // anticipate. Counted separately — a non-zero count here is what "some posts
      // still get through" looks like.
      if (!name) {
        if (occupiesSpace(post)) unresolvedVisible++;
        continue;
      }
      resolved++;
      post.setAttribute(DECIDED_ATTR, '1');

      // Empty allow-list: show everything until the user configures it. Same when
      // the feature's own toggle is off, regardless of what's actually in the list.
      if (!filteringEnabled() || allowed.size === 0 || allowed.has(name)) {
        var first = firstOf(post, name);
        if (first) {
          twins.set(post, first);
          hiddenCount++;
          post.setAttribute(HIDDEN_ATTR, '1');
          hiddenPosts.push(post);
          continue;
        }
        twins.delete(post);
        firsts.set(keyOf(post, name), post);
        unhide(post, post.closest(SCROLLER_SELECTOR));
      } else {
        hiddenCount++;
        post.setAttribute(HIDDEN_ATTR, '1');
        hiddenPosts.push(post);
      }
    }

    // Pass 2 — collapse what the hiding emptied out.
    for (var j = 0; j < hiddenPosts.length; j++) {
      collapseEmptyAncestors(hiddenPosts[j], hiddenPosts[j].closest(SCROLLER_SELECTOR));
      if (!occupiesSpace(hiddenPosts[j])) verifiedHidden++;
    }

    // One more batch may have been on its way, with a loader of its own.
    if (restedHeight) restLoader(true);
    var gapsCollapsed = collapseGaps(scroller);
    collapseSeparators();
    markEnd();
    console.log('[ffw] posts:', considered, '| sources:', resolved, '| hidden:', hiddenCount,
      '| verified:', verifiedHidden, '| unresolved-visible:', unresolvedVisible,
      '| gaps collapsed:', gapsCollapsed);
    scheduleLoadMore();
  }

  // With most of the feed filtered out the page can end up only a screen or two long
  // (on-device captures: 1 of 9 posts from the allow-list, 2 of 37, 12 of 32; the rest ads,
  // suggestions and everyone else). Facebook loads more only when the bottom is scrolled
  // near, and hidden posts take no height, so after a batch with nothing in it there is
  // nothing left to scroll and nothing triggers the next one. When what's left below the
  // viewport is short, the page is nudged so that Facebook fetches the next batch.
  //
  // Only as an extension of the user's own scrolling: after MAX_BATCHES batches, or
  // MAX_LOAD_MORE_ATTEMPTS nudges that brought nothing, it stops until the next touch. A
  // page left alone must not go on loading by itself.
  var loadMoreTimer = null;
  var loadMoreAttempts = 0;
  var batches = 0;
  var lastPostCount = 0;
  var MAX_LOAD_MORE_ATTEMPTS = 5;
  var MAX_BATCHES = 10;
  var RETRY_MS = 1500;
  // Screens of posts to keep ready below the one being read. Further away than NEAR the
  // page is nudged only once for each touch or batch: Facebook may not care yet, and
  // someone may be reading.
  // Facebook mostly answers within a second or three, but now and then takes fifteen (on-device
  // capture), and three screens are read faster than that.
  var AHEAD = 6;
  var NEAR = 1;
  var SETTLE_MS = 250;

  // What comes after the last post is Facebook's own loader: a grey post or a spinner, with
  // no text, and the next posts are fetched when it is seen (on-device captures:
  // data-on-first-visibility-action-id, data-on-visible-percentage). It used to be taken
  // for an empty band and hidden, over and over: the page jumped at the end of the feed,
  // and Facebook was kept from loading.
  function loaderStart(scroller) {
    var rows = scroller.children;
    var i = rows.length;
    while (i > 0 && !rows[i - 1].matches(POST_SELECTOR) && !rows[i - 1].querySelector(POST_SELECTOR)) i--;
    return i;
  }

  // When more was asked for and when it came, for the debug capture. Whether Facebook takes
  // the loader's early place for "seen" can only be told on the device: "drawn early" and
  // then posts, with no "reached" in between, is a yes.
  var loadLog = window.__ffwLoadLog = [];
  function logLoad(text) {
    var left = (visibleContentBottom() - window.innerHeight) / window.innerHeight;
    loadLog.push(new Date().toISOString().substring(11, 23) + ' ' + text + ' | screens left ' + left.toFixed(1));
    if (loadLog.length > 120) loadLog.shift();
  }

  // Whether a wait was Facebook's own answer being slow.
  try {
    new PerformanceObserver(function (list) {
      list.getEntries().forEach(function (e) {
        // Neither pictures nor videos. A 14.6s wait in a capture had no fetch to go with it.
        if (/^(img|image|css|video|audio)$/.test(e.initiatorType)) return;
        if (e.duration < 1500) return;
        logLoad('slow answer: ' + e.initiatorType + ' ' + (e.duration / 1000).toFixed(1) + 's ' + e.name.split('?')[0].slice(-60));
      });
    }).observe({ type: 'resource' });
  } catch (e) { /* only for the capture */ }

  var loggedCount = 0;
  function logBatch() {
    if (!isFeedPage()) return;
    var posts = document.querySelectorAll(POST_SELECTOR);
    if (posts.length === loggedCount) return;
    var kept = 0;
    for (var i = 0; i < posts.length; i++) if (!posts[i].closest('[' + HIDDEN_ATTR + ']')) kept++;
    logLoad('posts ' + loggedCount + ' -> ' + posts.length + ', shown ' + kept);
    loggedCount = posts.length;
  }

  // Facebook asks for more only once its loader is seen, that is at the very end, and the
  // reader waits there. So while the end is less than AHEAD screens away the loader is
  // drawn, unseen, in the middle of the screen instead of its own place. Only drawn: the
  // page's layout stays as it was. It is back in place before its place comes into view.
  var early = null;
  var earlyShift = 0;

  function placeEarly() {
    // Taken away by Facebook once the next posts are in.
    if (!early || !early.isConnected) return;
    var r = early.getBoundingClientRect();
    var top = r.top - earlyShift;
    var inPlace = top + r.height / 2 <= window.innerHeight;
    var shift = inPlace ? 0 : Math.round((window.innerHeight - r.height) / 2 - top);
    if (shift === earlyShift) return;
    if (!shift || !earlyShift) logLoad(shift ? 'loader drawn early' : 'loader reached');
    earlyShift = shift;
    early.style.transform = shift ? 'translateY(' + shift + 'px)' : '';
    early.style.opacity = shift ? '0' : '';
    early.style.pointerEvents = shift ? 'none' : '';
  }

  function askEarly(on) {
    if (early && (!on || !early.isConnected)) {
      early.style.transform = early.style.opacity = early.style.pointerEvents = '';
      early = null;
      earlyShift = 0;
    }
    if (!on) return;
    if (!early) {
      var scroller = document.querySelector(SCROLLER_SELECTOR);
      if (!scroller) return;
      for (var i = loaderStart(scroller); i < scroller.children.length && !early; i++) {
        if (scroller.children[i].getBoundingClientRect().height >= 40) early = scroller.children[i];
      }
    }
    placeEarly();
  }

  // Seen by nobody it would go on loading by itself, when nothing of what comes is wanted.
  // So after MAX_BATCHES it is put away until the next touch, its room left as it was.
  var restedHeight = 0;
  function restLoader(rest) {
    if (!rest && !restedHeight) return;
    if (rest) askEarly(false);
    var scroller = document.querySelector(SCROLLER_SELECTOR);
    if (!scroller) return;
    var rows = scroller.children;
    var room = 0;
    for (var i = loaderStart(scroller); i < rows.length; i++) {
      if (!rest) {
        rows[i].removeAttribute(GAP_ATTR);
        continue;
      }
      var height = rows[i].getBoundingClientRect().height;
      if (height < 40) continue;
      rows[i].setAttribute(GAP_ATTR, '1');
      room += height;
    }
    if (!rest) restedHeight = 0;
    else if (room) restedHeight = room;
    scroller.style.paddingBottom = restedHeight ? restedHeight + 'px' : '';
  }

  function hasLoader() {
    var scroller = document.querySelector(SCROLLER_SELECTOR);
    if (!scroller) return false;
    for (var i = loaderStart(scroller); i < scroller.children.length; i++) {
      if (scroller.children[i].getBoundingClientRect().height >= 40) return true;
    }
    return false;
  }

  function visibleContentBottom() {
    var bottom = 0;
    var scroller = document.querySelector(SCROLLER_SELECTOR);
    var items = scroller ? scroller.children : document.body.children;
    var end = scroller ? loaderStart(scroller) : items.length;
    for (var i = 0; i < end; i++) {
      if (items[i].hasAttribute(HIDDEN_ATTR) || !occupiesSpace(items[i])) continue;
      var r = items[i].getBoundingClientRect();
      if (r.bottom > bottom) bottom = r.bottom;
    }
    return bottom;
  }

  // The nudge must be invisible: a first version scrolled all the way to the bottom of
  // the page (and, on a short page, past the first post) and was reported as weird
  // downward scrolling right after opening the app. Now it only moves the page by a few
  // pixels, and only while nobody is moving it: no finger down, and no fling going on.
  // (It used to wait for 2s without a touch, which every new flick at the end of the feed
  // started over — the feed looked stuck exactly while the user was asking for more.)
  var fingers = 0;
  var lastScrollAt = 0;
  var nudging = false;

  function noteTouch(e) {
    fingers = e.touches ? e.touches.length : 0;
    loadMoreAttempts = 0;
    batches = 0;
    restLoader(false);
    scheduleLoadMore();
  }
  ['touchstart', 'touchend', 'touchcancel'].forEach(function (type) {
    window.addEventListener(type, noteTouch, { passive: true, capture: true });
  });
  window.addEventListener('scroll', function () {
    placeEarly();
    if (nudging) return;
    lastScrollAt = Date.now();
    scheduleLoadMore();
    if (!loadingTimer) loadingTimer = setTimeout(checkLoading, 150);
  }, { passive: true, capture: true });
  var NUDGE_PX = 3;

  function removeSpacer() {
    var spacer = document.getElementById('ffw-load-spacer');
    if (spacer) spacer.parentNode.removeChild(spacer);
  }

  // When the whole page is shorter than the screen there is nothing to scroll, so no
  // scroll event can happen at all. A temporary spacer makes the page just scrollable
  // by a few pixels, so a real (tiny) scroll and back produces the events Facebook's
  // own loader watches for.
  function nudgeScroll() {
    nudging = true;
    removeSpacer();
    var docH = document.documentElement.scrollHeight;
    var spacer = document.createElement('div');
    spacer.id = 'ffw-load-spacer';
    spacer.style.cssText = 'width:1px;pointer-events:none;height:' +
      Math.max(0, window.innerHeight + NUDGE_PX + 1 - docH) + 'px;';
    document.body.appendChild(spacer);

    var y = window.scrollY;
    var maxY = document.documentElement.scrollHeight - window.innerHeight;
    var delta = y + NUDGE_PX <= maxY ? NUDGE_PX : -NUDGE_PX;
    window.scrollTo(0, y + delta);
    var held = document.querySelector(SCROLLER_SELECTOR);
    // What is on the screen stays where it is meanwhile.
    if (held) held.style.transform = 'translateY(' + delta + 'px)';
    var sc = document.querySelector(SCROLLER_SELECTOR);
    if (sc) sc.dispatchEvent(new Event('scroll'));
    window.dispatchEvent(new Event('scroll'));
    setTimeout(function () {
      // Only put the page back if the user hasn't moved it themselves in the meantime.
      if (Math.abs(window.scrollY - (y + delta)) <= 1) window.scrollTo(0, y);
      if (held) held.style.transform = '';
      removeSpacer();
      setTimeout(function () { nudging = false; }, 50);
    }, 250);
  }

  function maybeLoadMore() {
    loadMoreTimer = null;
    if (!filteringEnabled() || allowed.size === 0 || !isFeedPage() || ended) {
      askEarly(false);
      showLoading(false);
      return;
    }
    var count = document.querySelectorAll(POST_SELECTOR).length;
    if (count === 0) {
      // Facebook's grey boxes: the feed itself is still on its way, and there is no "more"
      // to ask for. The first posts bring us back here.
      showLoading(false);
      return;
    }
    if (count > lastPostCount) {
      loadMoreAttempts = 0;
      batches++;
      // It may be the same loader as before, and has to come into view anew.
      if (early) {
        askEarly(false);
        lastPostCount = count;
        loadMoreTimer = setTimeout(maybeLoadMore, 50);
        return;
      }
    }
    lastPostCount = count;
    var left = visibleContentBottom() - window.innerHeight;
    if (left > AHEAD * window.innerHeight) {
      askEarly(false);
      showLoading(false);
      return;
    }
    if (left > NEAR * window.innerHeight && loadMoreAttempts > 0) {
      askEarly(batches < MAX_BATCHES);
      showLoading(false);
      return;
    }
    if (loadMoreAttempts >= MAX_LOAD_MORE_ATTEMPTS || batches >= MAX_BATCHES) {
      if (batches >= MAX_BATCHES) restLoader(true);
      showLoading(false);
      return;
    }
    askEarly(true);
    showLoading(left < 120);
    if (fingers > 0 || nudging || Date.now() - lastScrollAt < SETTLE_MS) {
      loadMoreTimer = setTimeout(maybeLoadMore, SETTLE_MS);
      return;
    }
    loadMoreAttempts++;
    logLoad('attempt ' + loadMoreAttempts + ' batch ' + batches);
    // The loader in view is all it should take; the nudge is for when it wasn't.
    if (!early || loadMoreAttempts > 1) nudgeScroll();
    loadMoreTimer = setTimeout(maybeLoadMore, RETRY_MS);
  }

  // After new posts there is nothing to wait out: the next look is at once.
  function scheduleLoadMore() {
    if (loadMoreTimer) {
      if (document.querySelectorAll(POST_SELECTOR).length <= lastPostCount) return;
      clearTimeout(loadMoreTimer);
    }
    loadMoreTimer = setTimeout(maybeLoadMore, SETTLE_MS);
  }

  // At the end of the feed, for as long as more is being asked for and Facebook shows
  // nothing of its own there.
  var loading = null;
  var loadingTimer = null;

  // The end may be reached, or left, while the next look at the feed is still to come.
  function checkLoading() {
    loadingTimer = null;
    var asking = loadMoreTimer !== null && loadMoreAttempts > 0 && batches < MAX_BATCHES;
    showLoading(asking && visibleContentBottom() - window.innerHeight < 120);
  }

  function showLoading(on) {
    if (!on || ended || hasLoader() || !window.__ffwFeedInView()) {
      if (loading) loading.style.display = 'none';
      return;
    }
    if (!loading || !loading.isConnected) {
      loading = document.createElement('div');
      loading.id = '__ffwLoading';
      loading.setAttribute('role', 'progressbar');
      loading.setAttribute('aria-label', 'Φορτώνει');
      loading.style.cssText = 'position:fixed;left:50%;bottom:108px;margin-left:-20px;z-index:999998;box-sizing:border-box;' +
        'width:40px;height:40px;padding:10px;border-radius:50%;background:rgba(35,41,48,0.94);pointer-events:none;';
      var ring = document.createElement('div');
      ring.style.cssText = 'box-sizing:border-box;width:20px;height:20px;border-radius:50%;' +
        'border:2.5px solid rgba(228,230,235,0.25);border-top-color:#e4e6eb;';
      loading.appendChild(ring);
      document.body.appendChild(loading);
      ring.animate([{ transform: 'rotate(0deg)' }, { transform: 'rotate(360deg)' }], { duration: 800, iterations: Infinity });
    }
    loading.style.display = 'block';
  }

  window.__ffwRefreshAllowed = function () {
    allowed = getAllowed();
    applyFilter(true);
  };

  // Hides newly-added unwanted posts synchronously, right in the mutation callback —
  // before the browser's next paint — rather than waiting for the debounced pass
  // below. An on-device screenshot caught an unwanted post at full size for a moment
  // during fast scrolling: new posts stream in constantly during infinite scroll, and
  // debouncing the *decision* along with the (expensive) collapse/gap cleanup meant a
  // post could paint once, full-size, before the deferred pass got to it. Only sets
  // HIDDEN_ATTR here — instant visually via the stylesheet rule — and deliberately
  // leaves DECIDED_ATTR unset, so the debounced applyFilter() pass still re-decides
  // and, for real, collapses these posts' now-empty wrappers; that part doesn't need
  // to be instant, only the hide does.
  function quickHideNewPosts(mutations) {
    if (!isFeedPage()) return;
    for (var m = 0; m < mutations.length; m++) {
      var added = mutations[m].addedNodes;
      for (var a = 0; a < added.length; a++) {
        var node = added[a];
        if (node.nodeType !== 1 || !node.querySelectorAll) continue;

        var candidates = node.matches && node.matches(POST_SELECTOR) ? [node] : [];
        var nested = node.querySelectorAll(POST_SELECTOR);
        for (var n = 0; n < nested.length; n++) candidates.push(nested[n]);

        for (var c = 0; c < candidates.length; c++) {
          var post = candidates[c];
          if (post.hasAttribute(HIDDEN_ATTR) || post.hasAttribute(DECIDED_ATTR)) continue;
          if (post.parentElement && post.parentElement.closest(POST_SELECTOR)) continue;
          if (window.__ffwIsComment(post)) continue;
          var name = sourceNameFor(post);
          if (name && ((filteringEnabled() && allowed.size > 0 && !allowed.has(name)) || firstOf(post, name))) {
            post.setAttribute(HIDDEN_ATTR, '1');
          }
        }
      }
    }
  }

  // The feed loads/scrolls in progressively; debounce so a burst of DOM mutations
  // triggers one re-filter pass instead of dozens.
  var pending = null;
  var observer = new MutationObserver(function (mutations) {
    quickHideNewPosts(mutations);
    if (pending) return;
    pending = requestAnimationFrame(function () {
      pending = null;
      applyFilter();
      logBatch();
    });
  });
  observer.observe(document.body, { childList: true, subtree: true });

  applyFilter();
  logBatch();
})();
