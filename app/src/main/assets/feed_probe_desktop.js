// Feed probe, desktop half (Debug → "Δοκιμή πηγών feed"). Not part of the normal app:
// it answers one question — can the feed's posts be read from the JSON www.facebook.com
// downloads for itself, instead of from rendered markup?
//
// Must run at document start: it wraps XMLHttpRequest/fetch before Facebook's own code
// captures references to them. Responses are only read, never altered or re-sent, and
// nothing leaves the page except the report FeedProbeScreen asks for.
//
// Field lookups search by key name (nearest match first) rather than by fixed path,
// because the exact nesting is precisely what this probe is meant to find out.
(function () {
  if (window.__ffwProbe) return;

  var MAX_NODES = 60000;
  var stories = {};
  var order = [];
  var stats = { graphql: 0, embedded: 0, parseErrors: 0, chunks: 0 };
  var categories = {};
  var seenScripts = typeof WeakSet === 'function' ? new WeakSet() : null;

  function isObject(v) { return v !== null && typeof v === 'object'; }

  // Breadth-first, so the match closest to the story itself wins over one buried in a
  // quoted post or a comment preview.
  function find(root, test) {
    var queue = [root];
    var i = 0;
    while (i < queue.length && i < MAX_NODES) {
      var node = queue[i++];
      var keys = Object.keys(node);
      for (var k = 0; k < keys.length; k++) {
        var value = node[keys[k]];
        var hit = test(keys[k], value, node);
        if (hit !== undefined && hit !== null) return hit;
        if (isObject(value)) queue.push(value);
      }
    }
    return null;
  }

  function findAll(root, test) {
    var out = [];
    find(root, function (key, value, node) {
      var hit = test(key, value, node);
      if (hit !== undefined && hit !== null && out.indexOf(hit) < 0) out.push(hit);
      return null;
    });
    return out;
  }

  function extract(story) {
    var actors = find(story, function (k, v) {
      return k === 'actors' && Array.isArray(v) && v.length && v[0] && v[0].name ? v : null;
    });
    return {
      id: String(story.post_id),
      author: actors ? actors.map(function (a) { return a.name; }).join(', ') : null,
      authorType: actors ? actors[0].__typename || null : null,
      group: find(story, function (k, v) {
        return isObject(v) && v.__typename === 'Group' && v.name ? v.name : null;
      }),
      text: find(story, function (k, v) {
        return k === 'message' && isObject(v) && typeof v.text === 'string' && v.text ? v.text : null;
      }),
      time: find(story, function (k, v) {
        return k === 'creation_time' && typeof v === 'number' ? v : null;
      }),
      url: find(story, function (k, v) {
        return typeof v === 'string' && /^(wwwURL|permalink_url|url)$/.test(k) &&
          /\/(posts|permalink|videos|reel|photo|watch|story\.php|permalink\.php)/.test(v) ? v : null;
      }),
      images: findAll(story, function (k, v) {
        return /image/i.test(k) && !/profile|icon/i.test(k) && isObject(v) &&
          typeof v.uri === 'string' && /fbcdn/.test(v.uri) && (v.width || 0) >= 200 ? v.uri : null;
      }).length,
      videos: findAll(story, function (k, v) {
        return typeof v === 'string' && /^https/.test(v) &&
          /playable_url|native_hd_url|native_sd_url|progressive_url/.test(k) ? v : null;
      }).length,
      reactions: find(story, function (k, v) {
        return k === 'reaction_count' && isObject(v) && typeof v.count === 'number' ? v.count : null;
      }),
      comments: find(story, function (k, v) {
        if (!/comment/i.test(k) || !isObject(v)) return null;
        if (typeof v.total_count === 'number') return v.total_count;
        return typeof v.count === 'number' ? v.count : null;
      }),
      feedbackId: find(story, function (k, v) {
        return k === 'feedback' && isObject(v) && typeof v.id === 'string' ? 'yes' : null;
      }),
      sponsored: !!find(story, function (k, v) {
        return k === 'sponsored_data' && isObject(v) ? true : null;
      }),
      quoted: !!find(story, function (k, v) {
        return k === 'attached_story' && isObject(v) ? true : null;
      }),
    };
  }

  function sizeOf(value) {
    try { return JSON.stringify(value).length; } catch (e) { return 0; }
  }

  // Outermost Story objects only: a story contains several partial copies of itself.
  function collect(root) {
    var stack = [root];
    var guard = 0;
    while (stack.length && guard++ < MAX_NODES * 4) {
      var node = stack.pop();
      if (typeof node.category === 'string' && isObject(node.node)) {
        categories[node.category] = (categories[node.category] || 0) + 1;
      }
      if (node.__typename === 'Story' && node.post_id) {
        var id = String(node.post_id);
        var size = sizeOf(node);
        if (!stories[id]) order.push(id);
        if (!stories[id] || size > stories[id].size) stories[id] = { size: size, raw: node };
        continue;
      }
      var keys = Object.keys(node);
      for (var k = keys.length - 1; k >= 0; k--) {
        if (isObject(node[keys[k]])) stack.push(node[keys[k]]);
      }
    }
  }

  // A streamed response is several JSON documents, one per line.
  function ingest(text) {
    if (typeof text !== 'string' || text.length < 2) return;
    text = text.replace(/^for\s*\(;;\);/, '');
    var parts;
    try {
      parts = [JSON.parse(text)];
    } catch (e) {
      parts = [];
      text.split('\n').forEach(function (line) {
        if (!line.trim()) return;
        try { parts.push(JSON.parse(line)); } catch (e2) { stats.parseErrors++; }
      });
    }
    parts.forEach(function (part) {
      stats.chunks++;
      if (isObject(part)) collect(part);
    });
  }

  function safely(fn) {
    try { fn(); } catch (e) { stats.lastError = String(e); }
  }

  function isGraphql(url) { return /\/api\/graphql/.test(String(url)); }

  var open = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function (method, url) {
    if (isGraphql(url)) {
      this.addEventListener('load', function () {
        var xhr = this;
        safely(function () {
          stats.graphql++;
          if (xhr.responseType === '' || xhr.responseType === 'text') ingest(xhr.responseText);
          else if (xhr.responseType === 'json' && isObject(xhr.response)) collect(xhr.response);
        });
      });
    }
    return open.apply(this, arguments);
  };

  var nativeFetch = window.fetch;
  if (nativeFetch) {
    window.fetch = function (input) {
      var promise = nativeFetch.apply(this, arguments);
      if (isGraphql(input && input.url ? input.url : input)) {
        promise.then(function (response) {
          return response.clone().text().then(function (text) {
            safely(function () { stats.graphql++; ingest(text); });
          });
        }).catch(function () {});
      }
      return promise;
    };
  }

  // The first few posts don't come from a request: they are inlined in the page.
  function readEmbedded() {
    var scripts = document.querySelectorAll('script[type="application/json"]');
    for (var i = 0; i < scripts.length; i++) {
      if (seenScripts) {
        if (seenScripts.has(scripts[i])) continue;
        seenScripts.add(scripts[i]);
      }
      var text = scripts[i].textContent || '';
      if (text.indexOf('post_id') < 0) continue;
      stats.embedded++;
      safely(function () { ingest(text); });
    }
  }
  document.addEventListener('DOMContentLoaded', readEmbedded);
  window.addEventListener('load', readEmbedded);

  // Shape of a story for writing the real extractor against: key paths with shortened
  // values. Anything that looks like a token or tracking blob is dropped, and so are
  // URL query strings, since this ends up in a file that gets shared.
  var SECRET_KEY = /track|token|encrypt|cursor|dtsg|session|signature|hash|client_id|payload|ft_ent|serialized/i;

  function skeleton(root) {
    var lines = [];
    (function visit(node, path, depth) {
      if (lines.length >= 900 || depth > 22) return;
      var isArray = Array.isArray(node);
      var keys = Object.keys(node);
      if (isArray) keys = keys.slice(0, 2);
      for (var i = 0; i < keys.length && lines.length < 900; i++) {
        var value = node[keys[i]];
        var here = path + (isArray ? '[' + keys[i] + ']' : '.' + keys[i]);
        if (value === null || /^__(module|isN|is[A-Z])/.test(keys[i])) continue;
        if (SECRET_KEY.test(keys[i])) { lines.push(here + ' = (redacted)'); continue; }
        if (isObject(value)) { visit(value, here, depth + 1); continue; }
        var shown = String(value);
        if (/^https?:/.test(shown)) shown = shown.split('?')[0];
        lines.push(here + ' = ' + JSON.stringify(shown.substring(0, 60)));
      }
    })(root, '', 0);
    return lines.join('\n');
  }

  window.__ffwProbe = {
    scroll: function () { window.scrollTo(0, document.documentElement.scrollHeight); },
    report: function () {
      safely(readEmbedded);
      var posts = order.map(function (id) { return extract(stories[id].raw); });
      var biggest = order.slice().sort(function (a, b) { return stories[b].size - stories[a].size; });
      // The richest story, plus a group post when that isn't one already.
      var samples = biggest.slice(0, 1);
      for (var i = 0; i < biggest.length; i++) {
        if (biggest[i] !== samples[0] && extract(stories[biggest[i]].raw).group) {
          samples.push(biggest[i]);
          break;
        }
      }
      var article = document.querySelector('[role="article"]');
      return JSON.stringify({
        location: location.origin + location.pathname + location.search,
        title: document.title,
        stats: stats,
        categories: categories,
        domArticles: document.querySelectorAll('[role="article"]').length,
        hasLoginForm: !!document.querySelector('input[name="pass"]'),
        posts: posts,
        structure: samples.map(function (id) { return 'STORY ' + id + '\n' + skeleton(stories[id].raw); })
          .join('\n\n') || (article ? 'NO STORIES; first article text: ' +
            (article.innerText || '').substring(0, 400) : 'NO STORIES, NO ARTICLES'),
      });
    },
  };
})();
