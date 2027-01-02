// Dresses Facebook's own page in the app's colours and makes room for the app's bar.
//
// Looks only: it adds one stylesheet of its own and marks rows with an attribute. It
// never taps, types, scrolls or requests anything — whatever is done on the page is done
// by the user's own finger.
//
// MARKUP NOTES (from on-device captures of m.facebook.com, dark mode):
//   - Backgrounds are ".bg-s<n>::before" rules in <style> tags that keep arriving as more
//     of the page loads. The numbers differ between page loads and mean nothing, so a
//     rule is recognised by the colour in it.
//   - Text colours are inline, "color:#5aa7ff".
//   - The feed's scroller has as direct children, in this order: pull-to-refresh spinner,
//     filler, logo row (43px), [role=tablist] (50px), "What's on your mind" (68px),
//     stories (235px, an .hscroller), then the posts. All are in the flow, so hiding one
//     leaves no gap.
(function () {
  if (window.__ffwDress) {
    window.__ffwDress();
    return;
  }

  var BAR_HEIGHT = 58;
  var ROW = 'data-ffw-dress-row';
  var SCROLLER = 'data-ffw-dress-feed';
  var root = document.documentElement;

  // What Facebook has, by "r,g,b", and what it becomes. Only the page's plain surfaces:
  // what lies over photos (see-through blacks and whites) stays as it is.
  var SURFACES = {
    '36,37,38': '#15191d', // cards, header
    '37,39,40': '#15191d',
    '28,28,29': '#15191d',
    '24,25,26': '#0a0c0e', // page
    '16,16,17': '#0a0c0e',
    '5,5,5': '#0a0c0e', // between posts
    '50,52,54': '#232930', // lines, fields
    '51,51,52': '#232930',
    '59,60,62': '#262d34', // link previews
    '62,64,66': '#262d34',
  };
  var BLUES = ['8,102,255', '45,136,255', '29,133,252', '24,119,242'];
  var BLUE_TEXT = ['#5aa7ff', '#1877f2', '#1d85fc', '#0866ff'];

  function look() {
    try {
      return JSON.parse(window.NativeDress.getLook());
    } catch (e) {
      return null;
    }
  }

  function isFeedPage() {
    return window.__ffwIsFeedPage();
  }

  // Far down the feed the rows on top may have been unloaded, hence the mark.
  function feedScroller() {
    var tabs = document.querySelector('[data-type="vscroller"] > [role="tablist"]');
    return tabs ? tabs.parentElement : document.querySelector('[data-type="vscroller"][' + SCROLLER + ']');
  }

  // Facebook's "Feeds", from its menu: everything followed, newest first. Same address and
  // title as the feed, a bar of its own with a row of choices under it (All, Groups,
  // Pages...), and no tabs. The app's bar covers Facebook's and leaves the choices.
  function chronologicalScroller() {
    var bar = document.querySelector('.fixed-container.top [data-testid="nav_bar_component"]');
    var choices = bar && bar.nextElementSibling;
    if (!choices || choices.children.length < 4) return null;
    for (var i = 0; i < choices.children.length; i++) {
      if (choices.children[i].getAttribute('role') !== 'button') return null;
    }
    return bar.closest('.fixed-container').parentElement.querySelector('[data-type="vscroller"]');
  }

  // Facebook's field over what a search found, with its arrow back. The app's own has the same
  // words in it; the row of kinds under it (Posts, People...) stays.
  function searchRow() {
    if (!/^\/search/.test(location.pathname)) return null;
    var field = document.querySelector('[data-type="vscroller"] > [data-type="container"] input.input-box');
    var row = field && field.closest('[data-type="vscroller"] > [data-type="container"]');
    return row && row.querySelector('[role="button"][aria-label="Back"]') && !row.querySelector('.hscroller') ? row : null;
  }

  function rgbOf(color) {
    var m = /^rgba?\((\d+), ?(\d+), ?(\d+)(?:, ?([\d.]+))?\)$/.exec(color || '');
    return m && (m[4] === undefined || Number(m[4]) === 1) ? m[1] + ',' + m[2] + ',' + m[3] : null;
  }

  function hexToRgb(hex) {
    var n = parseInt(hex.slice(1), 16);
    return [n >> 16, (n >> 8) & 255, n & 255].join(', ');
  }

  // Facebook's class names don't stay with one colour: it takes its style sheets away and
  // uses the same names again, so what was once blue may be a grey card later (on-device
  // capture). So what each sheet says is kept by sheet, and ours follows what is there now.
  var read = new WeakMap();
  var sheetsBefore = [];
  // Ours, by their selector.
  var painted = new Map();
  var lastLook = '';
  var PAINTED = /^\.(bg-s\d+|otf-\d+)::(before|after)$/;

  function repaint(selector, said, colors) {
    var out = [];
    var background = rgbOf(said.background);
    if (SURFACES[background]) out.push('background-color:' + SURFACES[background] + '!important');
    else if (BLUES.indexOf(background) >= 0) out.push('background-color:' + colors.strong + '!important');
    // The Like / Comment / Share pills.
    else if (/^rgba\(255, 255, 255, 0\.09/.test(said.background || '') && said.radius === '18px') {
      out.push('background-color:rgba(' + hexToRgb(colors.accent) + ', 0.14)!important');
    }
    var border = rgbOf(said.border);
    if (SURFACES[border]) out.push('border-color:' + SURFACES[border] + '!important');
    else if (BLUES.indexOf(border) >= 0) out.push('border-color:' + colors.accent + '!important');
    return out.length ? 'html ' + selector + '{' + out.join(';') + '}' : null;
  }

  // A later rule changes only what it says itself.
  function add(into, selector, said) {
    var all = into.get(selector);
    if (!all) into.set(selector, all = {});
    for (var key in said) if (said[key]) all[key] = said[key];
  }

  function inlineColor(property, hex, value) {
    // "background-color:" ends in "color:" too, hence what must come before.
    var forms = [property + ':' + hex, property + ': rgb(' + hexToRgb(hex) + ')'];
    var selectors = [];
    forms.forEach(function (form) {
      ['[style^="' + form + '"]', '[style*=" ' + form + '"]', '[style*=";' + form + '"]'].forEach(function (s) {
        selectors.push('html ' + s);
      });
    });
    return selectors.join(',') + '{' + property + ':' + value + '!important}';
  }

  function fixedRules(colors) {
    var css = BLUE_TEXT.map(function (hex) { return inlineColor('color', hex, colors.accent); });
    css.push(inlineColor('background-color', '#0866ff', colors.strong));
    css.push(inlineColor('background-color', '#18191a', '#15191d'));
    css.push(inlineColor('background-color', '#242526', '#15191d'));
    css.push(inlineColor('background-color', '#252728', '#15191d'));
    // "See more" lies over the end of the text, in the card's own colour.
    css.push('html .dark-mode .truncatable-text-collapsed .truncatable-text-affordance{background-color:' + SURFACES['36,37,38'] + '!important}');
    // The veil over the page while it refreshes, light grey on a dark page too.
    if (colors.dark) css.push('html .loading-overlay{background-color:rgba(21,25,29,0.6)!important}');
    // Badges on stories get their colour through a variable.
    css.push('html [style*="--nbc:#0866ff"]{--nbc:' + colors.strong + '!important}');
    css.push('html[data-ffw-bar="bare"] [' + SCROLLER + ']{padding-top:' + BAR_HEIGHT + 'px!important}');
    // The bar's room, only while the bar is there.
    css.push('html[data-ffw-bar="mine"] [' + SCROLLER + '],html[data-ffw-bar="all"] [' + SCROLLER + ']{padding-top:' + BAR_HEIGHT + 'px!important}');
    return css.join('\n');
  }

  function sheet(id) {
    var el = document.getElementById(id);
    if (!el) {
      el = document.createElement('style');
      el.id = id;
      (document.head || root).appendChild(el);
    }
    return el;
  }

  // Apart from the looks: stories and the new-post field hide with those switched off too.
  function rowRules() {
    var el = sheet('ffw-rows-style');
    if (el.textContent) return;
    el.textContent =
      'html[data-ffw-bar="mine"] [' + ROW + '="bar"],html[data-ffw-bar="page"] [' + ROW + '="bar"],' +
      // The choices of "Feeds" are in a header that is over the posts, not among them.
      'html[data-ffw-bar="bare"] [' + ROW + '="choices"],' +
      'html[data-ffw-top] [' + ROW + '="top"]{display:none!important}' +
      'html[data-ffw-bar="bare"] [' + ROW + '="header"]{height:' + BAR_HEIGHT + 'px!important}';
  }

  function paint(colors) {
    var key = colors.accent + colors.strong;
    var target = sheet('ffw-dress-style');
    var changed = false;
    if (key !== lastLook) {
      lastLook = key;
      changed = true;
      painted.clear();
      target.textContent = fixedRules(colors);
    }
    var sheets = [];
    var styles = document.querySelectorAll('style');
    for (var i = 0; i < styles.length; i++) {
      var el = styles[i];
      if (el.id.indexOf('ffw-') === 0 || !el.sheet) continue;
      var rules;
      try { rules = el.sheet.cssRules; } catch (e) { continue; }
      var was = read.get(el.sheet);
      if (!was || was.count > rules.length) {
        read.set(el.sheet, was = { count: 0, says: new Map() });
        changed = true;
      }
      for (var j = was.count; j < rules.length; j++) {
        var rule = rules[j];
        if (!PAINTED.test(rule.selectorText || '')) continue;
        add(was.says, rule.selectorText, {
          background: rule.style.backgroundColor,
          radius: rule.style.borderTopLeftRadius,
          border: rule.style.borderTopColor,
        });
        changed = true;
      }
      was.count = rules.length;
      sheets.push(el.sheet);
    }
    if (!changed && sheets.length === sheetsBefore.length && sheets.every(function (x, n) { return x === sheetsBefore[n]; })) return;
    sheetsBefore = sheets;
    var now = new Map();
    sheets.forEach(function (x) {
      read.get(x).says.forEach(function (said, selector) { add(now, selector, said); });
    });
    var wanted = new Map();
    now.forEach(function (said, selector) {
      var ours = repaint(selector, said, colors);
      if (ours) wanted.set(selector, ours);
    });
    // Changed one by one: writing the whole sheet anew has the browser work out the colours
    // of everything on the page again, for every batch of posts.
    painted.forEach(function (ours, selector) {
      if (wanted.get(selector) === ours.text) return;
      var at = [].indexOf.call(target.sheet.cssRules, ours.rule);
      if (at >= 0) target.sheet.deleteRule(at);
      painted.delete(selector);
    });
    wanted.forEach(function (text, selector) {
      if (painted.has(selector)) return;
      var at = target.sheet.insertRule(text, target.sheet.cssRules.length);
      painted.set(selector, { text: text, rule: target.sheet.cssRules[at] });
    });
  }

  function markChoices() {
    var choices = document.querySelector('.fixed-container.top [data-testid="nav_bar_component"]').nextElementSibling;
    var header = choices.closest('.fixed-container');
    for (var el = choices; el; el = el.nextElementSibling) mark(el, 'choices');
    for (var up = choices.parentElement; up; up = up === header ? null : up.parentElement) mark(up, 'header');
  }

  function mark(row, kind) {
    if (row.getAttribute(ROW) !== kind) row.setAttribute(ROW, kind);
  }

  // What Facebook puts over the first post: "bar" its own bars, "top" what the user chose
  // to hide. Anything not recognised is left alone.
  function markRows(scroller, colors) {
    var rows = scroller.children;
    var tabsAt = -1;
    for (var i = 0; i < rows.length; i++) {
      // In case the page puts a post where one of these rows was.
      if (rows[i].hasAttribute(ROW) && rows[i].querySelector('[data-tracking-duration-id]')) rows[i].removeAttribute(ROW);
      if (tabsAt < 0 && rows[i].getAttribute('role') === 'tablist') tabsAt = i;
    }
    if (tabsAt < 0) return;
    // nav_bar_watchdog.js forces this row visible, which would win over our rule.
    if (colors.on && (colors.hideBars || !colors.bar)) rows[tabsAt].style.removeProperty('display');
    mark(rows[tabsAt], 'bar');
    var logo = rows[tabsAt - 1];
    if (logo && logo.querySelector('[role="button"]') && !logo.querySelector('[data-tracking-duration-id]')) mark(logo, 'bar');
    for (var j = tabsAt + 1; j < rows.length && j < tabsAt + 8; j++) {
      var row = rows[j];
      if (row.querySelector('[data-tracking-duration-id]')) break;
      var composer = !!row.querySelector('[aria-label^="What\'s on your mind"],[aria-label^="Τι σκέφτ"]');
      // With only a story or two the row doesn't scroll and has no .hscroller (on-device
      // capture); its first card says what it is.
      var stories = !!row.querySelector('[aria-label="Create story"]') ||
        !!row.querySelector('.hscroller') && !!row.querySelector('[aria-label*="story" i],[aria-label*="ιστορί" i]');
      if (!composer && !stories) continue;
      if (composer ? colors.hideComposer : colors.hideStories) mark(row, 'top');
      else row.removeAttribute(ROW);
    }
  }

  // "notifications, 3 new, 5 of 6": the number Facebook has on its own tab.
  // Null until this page has shown its tabs: "Feeds" has none, and the app keeps what it knew.
  var lastUnread = null;
  function unread() {
    var tabs = document.querySelectorAll('[role="tab"][aria-label]');
    // No tabs, no news.
    if (!tabs.length) return lastUnread;
    lastUnread = 0;
    for (var i = 0; i < tabs.length; i++) {
      var m = /^notifications, ([\d,.]+)\+? new/i.exec(tabs[i].getAttribute('aria-label'));
      if (m) lastUnread = Number(m[1].replace(/[,.]/g, '')) || 0;
    }
    return lastUnread;
  }

  // Opening a photo, a menu or a post can leave title and address as they were, with the
  // feed still there underneath: the bar must not lie over those.
  // Only what can be tapped is found by elementFromPoint, the rest gives the body, so a few
  // points are tried and no answer leaves things as they were.
  var onTop = true;

  function feedOnTop(scroller) {
    for (var part = 0.5; part < 1; part += 0.1) {
      var ys = [part, 1 - part];
      for (var i = 0; i < ys.length; i++) {
        var at = document.elementFromPoint(window.innerWidth / 2, window.innerHeight * ys[i]);
        if (!at || at === document.body || at === root || at.id === 'screen-root') continue;
        if (at.closest('[id^="__ffw"]')) continue;
        // Facebook's veil while it refreshes: what is under it is still what's on.
        if (at.closest('.loading-overlay')) continue;
        onTop = scroller.contains(at) || at.contains(scroller);
        return onTop;
      }
    }
    return onTop;
  }

  // Dark is a class on Facebook's screen, so an empty page has none and neither has a first
  // skeleton. Only a page that stays without it is light. Null is for "can't tell yet": the
  // app keeps the colours it has, or all of it would turn white with every page on its way.
  var lightSince = 0;

  function darkness() {
    var screens = document.getElementById('screen-root');
    var dark = !!document.querySelector('.dark-mode');
    if (dark || document.readyState !== 'complete' || (screens && !screens.firstElementChild)) {
      lightSince = 0;
      return dark || null;
    }
    if (!lightSince) lightSince = Date.now();
    return Date.now() - lightSince < 2000 ? null : false;
  }

  var lastReport = '';

  function report(state) {
    var text = JSON.stringify(state);
    if (text === lastReport) return;
    lastReport = text;
    try { window.NativeDress.report(text); } catch (e) { /* not in the app */ }
  }

  // How much of Facebook's own top shows: "mine" none of it, "all" everything, under the
  // app's bar, "page" none, with the app's bar beside the page and not over it.
  function setBar(value) {
    if (root.getAttribute('data-ffw-bar') === value) return;
    if (value) root.setAttribute('data-ffw-bar', value);
    else root.removeAttribute('data-ffw-bar');
  }

  // Never on top since the page loaded: this isn't the page this was written for, and
  // Facebook's own rows must not stay hidden with no bar in their place.
  var wasOnTop = false;
  var since = Date.now();

  function undress() {
    setBar(null);
    var el = document.getElementById('ffw-dress-style');
    if (el) el.remove();
    lastLook = '';
  }

  var onFeed = false;

  function dress() {
    var colors = look();
    onFeed = isFeedPage();
    var chronological = colors && onFeed ? chronologicalScroller() : null;
    var scroller = chronological || (colors && onFeed ? feedScroller() : null);
    if (scroller && (colors.hideBars || colors.hideStories || colors.hideComposer)) {
      rowRules();
      markRows(scroller, colors);
      root.setAttribute('data-ffw-top', '1');
    } else {
      root.removeAttribute('data-ffw-top');
    }
    if (!colors || !colors.on) {
      undress();
      window.__ffwFeedShown = null;
      report({ feed: false, dark: darkness(), unread: 0 });
      return;
    }
    paint(colors);
    if (!colors.bar) {
      var page = colors.list ? feedScroller() : null;
      if (page) {
        rowRules();
        markRows(page, colors);
      }
      var search = colors.list ? searchRow() : null;
      if (search) {
        rowRules();
        mark(search, 'bar');
      }
      setBar(page || search ? 'page' : null);
      window.__ffwFeedShown = null;
      report({ feed: false, dark: darkness(), unread: 0 });
      return;
    }
    var shown = !!scroller && feedOnTop(scroller);
    if (shown) wasOnTop = true;
    if (scroller && (wasOnTop || Date.now() - since < 5000)) {
      if (chronological) {
        if (colors.hideBars) {
          rowRules();
          markChoices();
          if (!scroller.hasAttribute(SCROLLER)) scroller.setAttribute(SCROLLER, '1');
        }
        setBar(colors.hideBars ? 'bare' : 'feeds');
      } else {
        if (!scroller.hasAttribute(SCROLLER)) scroller.setAttribute(SCROLLER, '1');
        setBar(colors.hideBars ? 'mine' : 'all');
      }
    } else {
      setBar(null);
    }
    window.__ffwFeedShown = shown;
    report({
      feed: window.__ffwFeedShown,
      feeds: !!chronological && shown,
      dark: darkness(),
      unread: unread(),
    });
  }

  function safely() {
    try {
      dress();
    } catch (e) {
      // Half a dress is worse than none.
      try { root.removeAttribute('data-ffw-top'); undress(); window.__ffwFeedShown = null; report({ feed: false, dark: null, unread: 0 }); } catch (e2) { /* nothing left to do */ }
    }
  }

  window.__ffwDress = safely;
  safely();

  // While posts stream in only their colours are new; the rest is looked at when the page
  // turned into another one, and twice a second below.
  function onMutation() {
    var colors = look();
    var settled = colors && colors.on && colors.bar && root.hasAttribute('data-ffw-bar') && isFeedPage() === onFeed;
    if (!settled) { safely(); return; }
    try { paint(colors); } catch (e) { safely(); }
  }

  var timer = null;
  new MutationObserver(function () {
    if (timer) return;
    timer = setTimeout(function () { timer = null; onMutation(); }, 100);
  }).observe(root, { childList: true, subtree: true });

  // Opening and leaving a post changes the title and address, which isn't a mutation
  // that can be told apart; the other scripts look at the same pace.
  setInterval(safely, 500);
})();
