// The order of a post's comments. Facebook starts with "Most relevant", and has the others
// behind a menu: two buttons of ours beside it, «Όλα» and «Νεότερα», get there in one tap.
// With the setting on (Settings → Βελτιώσεις, off by default) the same is done by itself, once
// for each post, when its comments come near the screen.
//
// MARKUP NOTES (from on-device captures of m.facebook.com): over the comments is a
// [role=button][aria-label="Sorted by Most relevant , button, double tap to sort comments"].
// It opens a [role=dialog] with [role=radio]s named "Most relevant, ...", "Newest, ..." and
// "All comments, ...", and an "OK" button. A radio holds two marks, on and off, of which the
// one not in use has the class visibility-hidden. No address asks for an order.
//
// Whenever something isn't as in those, Facebook's own menu is left open for the user.
(function () {
  if (window.__ffwCommentSort) return;
  window.__ffwCommentSort = true;

  // A thread of comments is in a box that can scroll by itself, and the first one's content is
  // 3px taller than it (two on-device captures): the first swipe over it went into those
  // instead of the page. Menus scroll for a reason and are left alone.
  var boxes = document.createElement('style');
  boxes.id = 'ffw-comment-boxes';
  boxes.textContent = '[data-mcomponent="MScreen"]:not([role="dialog"]) ' +
    '[data-type="container"].vscroller{overflow:visible!important}';
  (document.head || document.documentElement).appendChild(boxes);

  var ROW = '[role="button"][aria-label^="Sorted by"]';
  var KINDS = { All: { name: 'All comments', label: 'Όλα' }, Newest: { name: 'Newest', label: 'Νεότερα' } };
  // In an on-device capture "OK" came right after the choice, Facebook's label changed and was
  // "Most relevant" again soon after. Its mark on the choice is made on the spot, and its server
  // may not have heard of it yet: so no faster than a finger.
  var MENU_MS = 300;
  var CHOICE_MS = 800;
  var LASTS_MS = 3000;
  var busy = null;
  // Facebook's menu is there and not shown: a way back now would be only out of the menu.
  var menuOpen = false;
  var leaving = false;
  var stopped = false;
  var lastAuto = 0;
  var chosenByUser = null;
  var done = new WeakSet();

  function log(text) {
    if (window.__ffwLog) window.__ffwLog('sort: ' + text);
  }

  function automatic() {
    try { return KINDS[window.NativeDisplay.getCommentSort()] || null; } catch (e) { return null; }
  }

  function look() {
    try {
      var l = JSON.parse(window.NativeDress.getLook());
      return l.on ? l : null;
    } catch (e) { return null; }
  }

  function screenOf(row) { return row.closest('[data-mcomponent="MScreen"]') || row; }

  // Beneath a post that is open there may be another, left behind.
  function row() {
    return [].filter.call(document.querySelectorAll(ROW), function (r) {
      return r.getClientRects().length > 0;
    }).pop() || null;
  }

  function sortedBy(r, kind) { return r.getAttribute('aria-label').indexOf('Sorted by ' + kind.name) === 0; }

  function radio(kind) {
    var r = document.querySelectorAll('[role="dialog"] [role="radio"][aria-label^="' + kind.name + '"]');
    return r[r.length - 1] || null;
  }

  function isOn(r) {
    var marks = r.querySelector('[data-type="multi"]');
    return r.getAttribute('aria-checked') === 'true' ||
      !!marks && marks.children.length === 2 && !marks.children[0].classList.contains('visibility-hidden') &&
      marks.children[1].classList.contains('visibility-hidden');
  }

  // What the comments are, only to tell later whether they are others.
  function comments() {
    var r = row();
    var list = r && r.parentElement;
    return list ? list.textContent.slice(r.textContent.length, r.textContent.length + 600) : '';
  }

  function until(what, ms, then) {
    var end = Date.now() + ms;
    (function look() {
      var found = what();
      if (found || Date.now() > end) then(found); else setTimeout(look, 60);
    })();
  }

  function choose(kind, by) {
    var r = row();
    if (busy || !r || sortedBy(r, kind)) return;
    busy = kind;
    done.add(screenOf(r));
    var from = Date.now();
    var before = comments();
    draw();
    // The menu isn't for the user to answer this time.
    document.documentElement.classList.add('ffw-sorting');

    // Back, if it was pressed meanwhile.
    function menuClosed() {
      if (!menuOpen) return;
      menuOpen = false;
      document.documentElement.classList.remove('ffw-sorting');
      if (!leaving) return;
      leaving = false;
      log('back, after the menu');
      // Out of a menu that wouldn't close first.
      if (document.querySelector('[role="dialog"] [role="radio"]')) history.go(-2); else history.back();
    }

    function end(how) {
      log(by + ' ' + kind.name + ': ' + how + ' after ' + (Date.now() - from) + 'ms, other comments: ' + (comments() !== before));
      busy = null;
      menuClosed();
      if (how !== 'done' && by === 'auto') stopped = true;
      draw();
    }

    menuOpen = true;
    r.click();
    until(function () { return radio(kind); }, 3000, function (choice) {
      if (!choice) return end('no menu');
      var menu = choice.closest('[role="dialog"]');
      function gone() { return !menu.isConnected || menu.getClientRects().length === 0; }
      setTimeout(function () { choice.click(); marked(); }, MENU_MS);
      function marked() {
        until(function () { return gone() || isOn(radio(kind) || choice); }, 3000, function (on) {
          if (!on) return end('not marked');
          setTimeout(confirm, CHOICE_MS);
        });
      }
      function confirm() {
        if (!gone()) {
          var ok = menu.querySelector('[role="button"][aria-label="OK"]');
          if (!ok) return end('no OK');
          ok.click();
        }
        until(gone, 3000, function (closed) {
          if (!closed) return end('menu stayed');
          menuClosed();
          until(function () { var now = row(); return now && sortedBy(now, kind); }, 8000, function (sorted) {
            if (!sorted) return end('not sorted');
            // What is left is to see that it lasts, with nothing in anyone's way.
            busy = null;
            draw();
            until(function () { var now = row(); return now && !sortedBy(now, kind); }, LASTS_MS, function (undone) {
              if (busy) return;
              end(undone ? 'taken back by Facebook' : 'done');
            });
          });
        });
      }
    });
  }

  function draw() {
    if (!document.getElementById('ffw-sort-style')) {
      var style = document.createElement('style');
      style.id = 'ffw-sort-style';
      style.textContent =
        '.ffw-sorting [role="dialog"]{opacity:0!important;pointer-events:none!important}' +
        '[data-ffw-sorts]{position:relative!important}' +
        '.ffw-sorts{position:absolute;right:4px;top:0;height:40px;display:flex}' +
        '.ffw-sorts>div{padding:0 4px;height:40px;display:flex;align-items:center}' +
        // Facebook lets nothing within a button of its own be touched.
        '[data-ffw-sorts] .ffw-sorts,[data-ffw-sorts] .ffw-sorts *{pointer-events:auto!important}' +
        '.ffw-sorts span{font:500 14px/30px sans-serif;padding:0 13px;border-radius:15px;' +
        'color:var(--c);box-shadow:inset 0 0 0 1px var(--c)}' +
        '.ffw-sorts [data-on] span{background:var(--c);color:var(--on)}' +
        '.ffw-sorts [data-busy] span{animation:ffw-sort .6s infinite alternate}' +
        '@keyframes ffw-sort{to{opacity:.35}}';
      document.head.appendChild(style);
    }
    var r = row();
    if (!r) return;
    var box = r.querySelector('.ffw-sorts');
    if (!box) {
      box = document.createElement('div');
      box.className = 'ffw-sorts';
      Object.keys(KINDS).forEach(function (key) {
        var b = document.createElement('div');
        b.setAttribute('role', 'button');
        b.setAttribute('data-ffw-sort', key);
        b.appendChild(document.createElement('span')).textContent = KINDS[key].label;
        box.appendChild(b);
      });
      r.setAttribute('data-ffw-sorts', '');
      r.appendChild(box);
    }
    var l = look();
    box.style.setProperty('--c', l ? l.accent : '#1877f2');
    box.style.setProperty('--on', l ? l.onAccent : '#ffffff');
    [].forEach.call(box.children, function (b) {
      var kind = KINDS[b.getAttribute('data-ffw-sort')];
      b.toggleAttribute('data-on', sortedBy(r, kind));
      b.toggleAttribute('data-busy', busy === kind);
    });
  }

  function auto() {
    var kind = automatic();
    var r = kind && !busy && !stopped && row();
    if (!r || sortedBy(r, kind) || done.has(screenOf(r))) return;
    if (chosenByUser === location.href || Date.now() - lastAuto < 3000) return;
    var at = r.getBoundingClientRect();
    if (at.top > window.innerHeight * 1.5 || at.bottom < 0) return;
    // Someone is writing, or answering a menu.
    var a = document.activeElement;
    if (a && (a.tagName === 'INPUT' || a.tagName === 'TEXTAREA' || a.isContentEditable)) return;
    if (document.querySelector('[role="dialog"]')) return;
    lastAuto = Date.now();
    choose(kind, 'auto');
  }

  // Asked by the app before it goes back: true is for "it will be done from here".
  window.__ffwBackLater = function () {
    if (menuOpen) leaving = true;
    return menuOpen;
  };

  window.addEventListener('click', function (e) {
    if (!e.target.closest) return;
    if (menuOpen && e.isTrusted) {
      // The page is about to change under the finger; only its arrow back is remembered.
      if (e.target.closest('[role="button"][aria-label="Back"]')) leaving = true;
      e.preventDefault();
      e.stopImmediatePropagation();
      return;
    }
    var b = e.target.closest('[data-ffw-sort]');
    // What the user picks, here or in Facebook's menu, stays.
    if (e.isTrusted && (b || e.target.closest(ROW))) chosenByUser = location.href;
    if (!b) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    choose(KINDS[b.getAttribute('data-ffw-sort')], 'tap');
  }, true);

  var waiting = null;
  function soon() {
    if (waiting) return;
    waiting = setTimeout(function () { waiting = null; draw(); auto(); }, 250);
  }
  new MutationObserver(soon).observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['aria-label'] });
  window.addEventListener('scroll', soon, { capture: true, passive: true });
  soon();
})();
