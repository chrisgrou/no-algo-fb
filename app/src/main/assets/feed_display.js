// Feed display toggles (Feature: hide reactions / hide suggested groups / hide
// suggested people). All off by default and controlled from Settings — see
// FeedDisplayPreferences.
(function () {
  if (window.__ffwDisplayInstalled) return;
  window.__ffwDisplayInstalled = true;

  var HIDDEN_ATTR = 'data-ffw-display-hidden';
  // Classification is permanent once decided (an element either is or isn't a
  // reaction pill / suggested-groups block / suggested-people block); the CHECKED
  // attrs memoize that decision so a long infinite-scroll session only ever
  // re-classifies nodes newly added since the last pass — the same reasoning
  // feed_filter.js's DECIDED_ATTR documents. Whether a classified element is actually
  // hidden is separate and re-applied every pass instead, since that depends on the
  // current (togglable) preference, not on anything about the node itself.
  var REACTION_CHECKED_ATTR = 'data-ffw-reaction-checked';
  var REACTION_MARK_ATTR = 'data-ffw-is-reaction';
  var SUGGESTED_CHECKED_ATTR = 'data-ffw-suggested-checked';
  var SUGGESTED_MARK_ATTR = 'data-ffw-is-suggested';
  var PEOPLE_CHECKED_ATTR = 'data-ffw-people-checked';
  var PEOPLE_MARK_ATTR = 'data-ffw-is-people';
  var CREATORS_CHECKED_ATTR = 'data-ffw-creators-checked';
  var CREATORS_MARK_ATTR = 'data-ffw-is-creators';
  var SCROLLER_SELECTOR = '[data-type="vscroller"]';

  if (!document.getElementById('ffw-display-style')) {
    var style = document.createElement('style');
    style.id = 'ffw-display-style';
    style.textContent = '[' + HIDDEN_ATTR + '="1"]{display:none !important;}' +
      '[data-ffw-shorter]{height:var(--ffw-height) !important;}';
    (document.head || document.documentElement).appendChild(style);
  }

  function prefs() {
    try {
      return {
        hideReactions: !!(window.NativeDisplay && window.NativeDisplay.getHideReactions()),
        hideSuggested: !!(window.NativeDisplay && window.NativeDisplay.getHideSuggested()),
        hidePeople: !!(window.NativeDisplay && window.NativeDisplay.getHidePeopleYouMayKnow()),
        hideCreators: !!(window.NativeDisplay && window.NativeDisplay.getHideCreators()),
        hideRelated: !!(window.NativeDisplay && window.NativeDisplay.getHideRelated && window.NativeDisplay.getHideRelated()),
        hideQuestion: !!(window.NativeDisplay && window.NativeDisplay.getHideQuestion && window.NativeDisplay.getHideQuestion()),
      };
    } catch (e) {
      return { hideReactions: false, hideSuggested: false, hidePeople: false, hideCreators: false, hideRelated: false, hideQuestion: false };
    }
  }

  function setHidden(el, hidden) {
    if (hidden) el.setAttribute(HIDDEN_ATTR, '1');
    else el.removeAttribute(HIDDEN_ATTR);
  }

  // Matches the reaction-count pill's own accessible name — confirmed against two
  // separate on-device captures, not guessed, and it turns out to differ by level:
  // a comment's pill reads "2 reactions"/"1 Reaction", but a post's own pill (what
  // the "👍 1" summary above the Like/Comment/Share row actually is) reads "1
  // reacted. Tap to see comments and reactions" or "You and 333 others reacted. Tap
  // to see comments and reactions" instead — a completely different accessible-name
  // shape. The comment-level pattern alone was hiding comment reactions fine while
  // leaving every post's own reaction pill untouched, which is what was reported.
  var REACTIONS_RE = /^\d+\s+reactions?$/i;
  var REACTED_RE = /reacted\.\s*tap to see comments and reactions$/i;

  function applyReactions(enabled) {
    var newNodes = document.querySelectorAll('[aria-label]:not([' + REACTION_CHECKED_ATTR + '])');
    for (var i = 0; i < newNodes.length; i++) {
      var node = newNodes[i];
      node.setAttribute(REACTION_CHECKED_ATTR, '1');
      var label = (node.getAttribute('aria-label') || '').trim();
      if (REACTIONS_RE.test(label) || REACTED_RE.test(label)) node.setAttribute(REACTION_MARK_ATTR, '1');
    }
    var marked = document.querySelectorAll('[' + REACTION_MARK_ATTR + '="1"]');
    for (var j = 0; j < marked.length; j++) setHidden(marked[j], enabled);
  }

  // Facebook's own group-suggestion and people-suggestion carousels don't carry a
  // distinctive selector (unlike a post's data-tracking-duration-id), so this looks
  // for the block's exact heading text instead and climbs to whatever direct child of
  // the feed scroller contains it — the same "climb to the nearest scroller child"
  // shape feed_filter.js uses for a post's own wrapper. Shared by applySuggested() and
  // applyPeopleYouMayKnow() below, which only differ in the heading text they match
  // and which attrs they memoize under.
  function applyHeadingBlock(headingTexts, checkedAttr, markAttr, enabled) {
    var newLeaves = document.querySelectorAll('*:not([' + checkedAttr + '])');
    for (var i = 0; i < newLeaves.length; i++) {
      var el = newLeaves[i];
      el.setAttribute(checkedAttr, '1');
      if (el.children.length > 0) continue;
      var text = (el.textContent || '').trim();
      if (headingTexts.indexOf(text.toLowerCase()) < 0) continue;

      var scroller = el.closest(SCROLLER_SELECTOR);
      var node = el;
      var guard = 0;
      while (node.parentElement && node.parentElement !== scroller && guard++ < 12) {
        node = node.parentElement;
      }
      node.setAttribute(markAttr, '1');
    }
    var marked = document.querySelectorAll('[' + markAttr + '="1"]');
    for (var j = 0; j < marked.length; j++) setHidden(marked[j], enabled);
  }

  // Compared lowercased, so a change in capitalization (the real "People You May Know"
  // heading is title-cased, which an exact-case match once missed entirely) can't break
  // it again. Only the English texts are confirmed against real captures; the Greek
  // ones are best guesses at Facebook's Greek wording for the same blocks.
  var SUGGESTED_HEADINGS = ['suggested for you', 'προτάσεις για εσάς', 'προτεινόμενα για εσάς'];
  var PEOPLE_HEADINGS = ['people you may know', 'άτομα που μπορεί να γνωρίζετε', 'άτομα που ίσως γνωρίζετε'];
  var CREATORS_HEADINGS = ['discover more creators to follow'];

  function applySuggested(enabled) {
    applyHeadingBlock(SUGGESTED_HEADINGS, SUGGESTED_CHECKED_ATTR, SUGGESTED_MARK_ATTR, enabled);
  }

  function applyPeopleYouMayKnow(enabled) {
    applyHeadingBlock(PEOPLE_HEADINGS, PEOPLE_CHECKED_ATTR, PEOPLE_MARK_ATTR, enabled);
  }

  function applyCreators(enabled) {
    applyHeadingBlock(CREATORS_HEADINGS, CREATORS_CHECKED_ATTR, CREATORS_MARK_ATTR, enabled);
  }

  // "Related groups", between a post and its comments. Not by applyHeadingBlock(): where there
  // are comments the block is in the same box as them, and climbing would hide them all. It is
  // what its heading, an h3, is directly in (four captures, with comments and without).
  var RELATED_HEADINGS = ['related groups', 'σχετικές ομάδες'];
  var RELATED_ATTR = 'data-ffw-is-related';
  var SHORTER_ATTR = 'data-ffw-shorter';

  function relatedBlocks() {
    var blocks = [];
    var headings = document.querySelectorAll('h3');
    for (var i = 0; i < headings.length; i++) {
      if (RELATED_HEADINGS.indexOf((headings[i].textContent || '').trim().toLowerCase()) < 0) continue;
      var block = headings[i].parentElement;
      // Never anything with a comment in it, however the page may come to be built.
      if (block && !block.querySelector('[aria-label^="Comment menu"]')) blocks.push(block);
    }
    return blocks;
  }

  // "Are you interested in this post?", in a post, in the feed and on its own page (six of
  // them in four captures, all alike): what holds its two buttons, and the boxes around that
  // with nothing else in them.
  function questionBlocks() {
    var blocks = [];
    var buttons = document.querySelectorAll('[role="button"][aria-label="Not interested"]');
    for (var i = 0; i < buttons.length; i++) {
      var block = buttons[i].parentElement;
      if (!block || !block.querySelector('[role="button"][aria-label="Interested"]')) continue;
      var text = block.textContent;
      // The post's own words are never in it.
      if (text.length > 120) continue;
      while (block.parentElement && !block.parentElement.matches(SCROLLER_SELECTOR) &&
        block.parentElement.textContent === text) block = block.parentElement;
      blocks.push(block);
    }
    return blocks;
  }

  function px(value) { return parseFloat(value) || 0; }

  function applyBlocks(p) {
    var seen = [];
    var shorter = [];
    var less = new Map();
    function take(block, enabled) {
      seen.push(block);
      block.setAttribute(RELATED_ATTR, '1');
      setHidden(block, enabled);
      if (!enabled || !block.closest(SCROLLER_SELECTOR)) return;
      // The boxes around have their height written on them, so what is hidden in them would
      // leave as much room empty at their end. Theirs is less by as much, and never "auto":
      // Facebook has what is off the screen not laid out, and that would then be 0 high.
      var room = px(block.style.height) + px(block.style.marginTop);
      for (var up = block.parentElement; up && !up.matches(SCROLLER_SELECTOR); up = up.parentElement) {
        if (!/px$/.test(up.style.height)) continue;
        if (shorter.indexOf(up) < 0) shorter.push(up);
        less.set(up, (less.get(up) || 0) + room);
      }
    }
    relatedBlocks().forEach(function (block) { take(block, p.hideRelated); });
    questionBlocks().forEach(function (block) { take(block, p.hideQuestion); });
    shorter.forEach(function (el) {
      // Facebook's own height stays written as it was; the stylesheet has the other one.
      el.style.setProperty('--ffw-height', Math.max(0, px(el.style.height) - less.get(el)) + 'px');
      el.setAttribute(SHORTER_ATTR, '1');
    });
    // Facebook uses its elements again for other things.
    document.querySelectorAll('[' + RELATED_ATTR + ']').forEach(function (el) {
      if (seen.indexOf(el) >= 0) return;
      el.removeAttribute(RELATED_ATTR);
      setHidden(el, false);
    });
    document.querySelectorAll('[' + SHORTER_ATTR + ']').forEach(function (el) {
      if (shorter.indexOf(el) >= 0) return;
      el.removeAttribute(SHORTER_ATTR);
      el.style.removeProperty('--ffw-height');
    });
  }

  function apply() {
    var p = prefs();
    applyBlocks(p);
    applyReactions(p.hideReactions);
    applySuggested(p.hideSuggested);
    applyPeopleYouMayKnow(p.hidePeople);
    applyCreators(p.hideCreators);
  }

  // Re-applies against the current preference values (not just newly-added DOM) so
  // flipping a toggle in Settings takes effect on the already-loaded feed without a
  // refresh — Settings calls this the same way it does __ffwRefreshAllowed.
  window.__ffwRefreshDisplay = apply;

  apply();

  var timer = null;
  var observer = new MutationObserver(function (mutations) {
    // Before it is ever drawn, not after the wait below.
    if (document.querySelector('h3,[aria-label="Not interested"]')) applyBlocks(prefs());
    // Classification is memoized per node (see REACTION_CHECKED_ATTR above), which
    // would otherwise permanently skip re-checking a node whose content just changed
    // — exactly the case this observer exists to catch. An on-device capture caught
    // this failing for real: a "Suggested for you" block's heading <span> already
    // carried SUGGESTED_CHECKED_ATTR with no matching SUGGESTED_MARK_ATTR anywhere
    // near it, yet its textContent read exactly "Suggested for you" — Facebook's own
    // virtualization recycles DOM nodes as the feed scrolls (reusing the same <span>
    // for different text each time) rather than creating fresh ones, so this exact
    // node had at some point held different, non-matching text, gotten marked "not a
    // heading" for good, and was later recycled to show this heading without ever
    // being reconsidered.
    //
    // A second on-device capture, after the first fix, found the SAME symptom again —
    // clearing just the mutated node itself (m.target) wasn't enough. Facebook can
    // recycle a whole subtree in one move (e.g. appending pre-built children to a
    // container, a single childList mutation whose target is that container), leaving
    // a descendant leaf's own stale checkedAttr untouched even though it visually now
    // shows different content. Clearing the whole subtree under the mutated node — not
    // just the node itself — covers that: any already-checked descendant gets
    // reconsidered too, however deep the actual recycling happened. Un-marked on every
    // mutation type — attribute (the aria-label case above), childList (a leaf's text
    // node replaced wholesale, or a subtree recycled into place), and characterData (a
    // text node's value edited in place) — so the debounced apply() below re-classifies
    // whichever node(s) actually changed, however they changed.
    for (var i = 0; i < mutations.length; i++) {
      var m = mutations[i];
      var el = m.target.nodeType === 1 ? m.target : m.target.parentElement;
      if (!el) continue;
      el.removeAttribute(REACTION_CHECKED_ATTR);
      el.removeAttribute(SUGGESTED_CHECKED_ATTR);
      el.removeAttribute(PEOPLE_CHECKED_ATTR);
      el.removeAttribute(CREATORS_CHECKED_ATTR);
      var stale = el.querySelectorAll(
        '[' + REACTION_CHECKED_ATTR + '], [' + SUGGESTED_CHECKED_ATTR + '], ' +
          '[' + PEOPLE_CHECKED_ATTR + '], [' + CREATORS_CHECKED_ATTR + ']',
      );
      for (var s = 0; s < stale.length; s++) {
        stale[s].removeAttribute(REACTION_CHECKED_ATTR);
        stale[s].removeAttribute(SUGGESTED_CHECKED_ATTR);
        stale[s].removeAttribute(PEOPLE_CHECKED_ATTR);
        stale[s].removeAttribute(CREATORS_CHECKED_ATTR);
      }
    }
    if (timer) return;
    timer = setTimeout(function () {
      timer = null;
      apply();
    }, 80);
  });
  // attributeFilter: ['aria-label'], not attributes:true broadly — an earlier version
  // of a different script watched every attribute and measurably
  // slowed the cold-launch feed render. But childList alone missed real cases here:
  // the reaction pill's aria-label ("N reactions") isn't always present on the node
  // when it's first inserted — Facebook sets it slightly later, an attribute-only
  // change with no accompanying childList mutation — so those pills were never
  // reclassified and stayed unhidden. Scoping the filter to just aria-label keeps
  // this cheap while still catching that case. characterData:true is new (see above)
  // and deliberately unfiltered — there's no equivalent attribute-name filter for it,
  // and it only fires for an actual text value change, not every mutation broadly.
  observer.observe(document.body, {
    childList: true,
    subtree: true,
    attributes: true,
    attributeFilter: ['aria-label'],
    characterData: true,
  });
})();
