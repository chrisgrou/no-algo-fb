// Native feed source. Runs at document start in NativeFeedController's own WebView, on
// www.facebook.com's chronological "Feeds" page, and turns the JSON that page downloads
// for itself into plain post objects handed to NativeFeed.onPosts. Not injected into the
// classic feed's WebView.
//
// Responses are only read, never altered or re-sent. It has to run before Facebook's own
// code so that XMLHttpRequest/fetch are wrapped before anything keeps a reference to them.
//
// Where the fields live (from an on-device capture, 83 of 83 posts complete):
//   story.comet_sections.content.story       actors, message, wwwURL, attachments,
//                                            attached_story (a shared post)
//   story.comet_sections.context_layout      ...story.to: the group, name and picture
//   story.comet_sections.timestamp           creation_time
//   story.comet_sections.feedback            reaction_count, comments.total_count
// The first two levels are read by path; anything deeper is searched by key name, since
// the nesting below that differs between post types.
(function () {
  if (window.__ffwFeed) return;

  var MAX_NODES = 60000;
  var sizes = {};
  var pending = {};
  var pendingTimer = null;
  var samples = [];
  var stats = { graphql: 0, embedded: 0, parseErrors: 0, stories: 0, ads: 0, failed: 0 };
  var seenScripts = new WeakSet();

  function isObject(v) { return v !== null && typeof v === 'object'; }

  // Breadth-first: the match closest to the root wins.
  function each(root, visit) {
    if (!isObject(root)) return;
    var queue = [root];
    for (var i = 0; i < queue.length && i < MAX_NODES; i++) {
      var node = queue[i];
      var keys = Object.keys(node);
      for (var k = 0; k < keys.length; k++) {
        var value = node[keys[k]];
        if (visit(keys[k], value) === true) return;
        if (isObject(value)) queue.push(value);
      }
    }
  }

  function find(root, test) {
    var found = null;
    each(root, function (key, value) {
      var hit = test(key, value);
      if (hit === undefined || hit === null) return false;
      found = hit;
      return true;
    });
    return found;
  }

  function at(root) {
    for (var i = 1; i < arguments.length && root; i++) root = root[arguments[i]];
    return root === undefined ? null : root;
  }

  // Facebook scrambles the letters of the names that would give an ad away
  // ("SposnoredDaat"), so compare them as a bag of letters.
  function letters(s) { return s.toLowerCase().split('').sort().join(''); }
  var AD_TYPE = letters('SponsoredData');

  function isAd(story) {
    return Object.keys(story).some(function (key) {
      var value = story[key];
      return isObject(value) && typeof value.__typename === 'string' &&
        value.__typename.length === 13 && letters(value.__typename) === AD_TYPE;
    });
  }

  // The largest picture a media object offers.
  function pictureOf(media) {
    var best = null;
    function consider(key, value) {
      if (!/image|thumbnail/i.test(key) || !isObject(value)) return;
      var image = typeof value.uri === 'string' ? value : value.image;
      if (!isObject(image) || typeof image.uri !== 'string' || !/^https:/.test(image.uri)) return;
      if (!best || (image.width || 0) > best.width) {
        best = { uri: image.uri, width: image.width || 0, height: image.height || 0 };
      }
    }
    Object.keys(media).forEach(function (key) { consider(key, media[key]); });
    return best;
  }

  function mediaIn(attachments) {
    var byId = {};
    var out = [];
    each(attachments, function (key, value) {
      if (!isObject(value) || !value.id || !/^(Photo|Video)$/.test(value.__typename || '')) return;
      var picture = pictureOf(value);
      if (!picture) return;
      var known = byId[value.id];
      if (known) {
        // The same photo shows up several times, at different sizes.
        if (picture.width > known.width) {
          known.uri = picture.uri; known.width = picture.width; known.height = picture.height;
        }
        return;
      }
      byId[value.id] = {
        uri: picture.uri, width: picture.width, height: picture.height,
        video: value.__typename === 'Video',
      };
      out.push(byId[value.id]);
    });
    return out;
  }

  // Outbound links are wrapped in a tracking redirect; hand over the real destination.
  function unwrap(url) {
    try {
      var parsed = new URL(url);
      if (/^lm?\.facebook\.com$/.test(parsed.hostname)) return parsed.searchParams.get('u') || url;
      return url;
    } catch (e) { return null; }
  }

  function isExternal(url) {
    try {
      var parsed = new URL(url);
      return /^https?:$/.test(parsed.protocol) && !/(^|\.)(facebook|fb)\.com$/.test(parsed.hostname);
    } catch (e) { return false; }
  }

  function linkIn(attachments) {
    var url = find(attachments, function (key, value) {
      if (typeof value !== 'string' || !/^(url|external_url)$/.test(key)) return null;
      var target = unwrap(value);
      return target && isExternal(target) ? target : null;
    });
    if (!url) return null;
    return {
      url: url,
      title: find(attachments, function (key, value) {
        return /^(title_with_entities|title)$/.test(key) && isObject(value) && value.text ? value.text : null;
      }),
      image: find(attachments, function (key, value) {
        if (!isObject(value) || typeof value.uri !== 'string') return null;
        return /share_image|^image$/.test(key) && /^https:/.test(value.uri) ? value.uri : null;
      }),
    };
  }

  function bodyOf(content) {
    var actor = (content.actors || [])[0] || {};
    var attachments = content.attachments || [];
    var media = mediaIn(attachments);
    var message = content.message || find(content.comet_sections, function (key, value) {
      return key === 'message' && isObject(value) && value.text ? value : null;
    });
    return {
      author: actor.name || null,
      authorPicture: at(actor, 'profile_picture', 'uri'),
      text: (message && message.text) || '',
      media: media,
      link: media.length ? null : linkIn(attachments),
    };
  }

  function extract(story) {
    var sections = story.comet_sections || {};
    var content = at(sections, 'content', 'story') || story;
    var post = bodyOf(content);
    // Listed more than once, and only some of the copies carry the picture.
    var groupName = null;
    var groupPicture = null;
    each({ a: story.to, b: sections.context_layout }, function (key, value) {
      if (!isObject(value) || value.__typename !== 'Group' || !value.name) return false;
      groupName = groupName || value.name;
      groupPicture = groupPicture || at(value, 'profile_picture', 'uri');
      return !!groupPicture;
    });
    post.id = String(story.post_id);
    post.group = groupName;
    post.groupPicture = groupPicture;
    post.time = at(sections, 'timestamp', 'story', 'creation_time') || story.creation_time ||
      find(sections.context_layout, function (key, value) {
        return key === 'creation_time' && typeof value === 'number' ? value : null;
      });
    post.url = content.wwwURL || story.permalink_url || at(sections, 'timestamp', 'story', 'url') || null;
    post.reactions = find(sections.feedback, function (key, value) {
      return key === 'reaction_count' && isObject(value) && typeof value.count === 'number' ? value.count : null;
    });
    post.comments = find(sections.feedback, function (key, value) {
      return key === 'comments' && isObject(value) && typeof value.total_count === 'number' ? value.total_count : null;
    });
    var shared = content.attached_story || story.attached_story;
    if (shared) {
      post.shared = bodyOf(shared);
      if (!post.shared.author && !post.shared.text && !post.shared.media.length) post.shared = null;
    }
    return post;
  }

  function flush() {
    pendingTimer = null;
    var posts = Object.keys(pending).map(function (id) { return pending[id]; });
    pending = {};
    if (posts.length) window.NativeFeed.onPosts(JSON.stringify(posts));
  }

  function accept(story) {
    var id = String(story.post_id);
    var size = JSON.stringify(story).length;
    // The same story can arrive again in a thinner form; keep the fullest.
    if (sizes[id] >= size) return;
    if (!sizes[id]) stats.stories++;
    sizes[id] = size;
    samples.unshift(story);
    samples.length = Math.min(samples.length, 3);
    if (isAd(story)) { stats.ads++; return; }
    var post = extract(story);
    if (!post.author || !post.time) { stats.failed++; return; }
    pending[id] = post;
    if (!pendingTimer) pendingTimer = setTimeout(flush, 100);
  }

  // Outermost stories only: a story contains partial copies of itself and shared ones.
  function collect(root) {
    var stack = [root];
    while (stack.length) {
      var node = stack.pop();
      if (node.__typename === 'Story' && node.post_id) {
        safely(function () { accept(node); });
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
    text = text.replace(/^for\s*\(;;\);/, '');
    var parts = [];
    try {
      parts.push(JSON.parse(text));
    } catch (e) {
      text.split('\n').forEach(function (line) {
        if (!line.trim()) return;
        try { parts.push(JSON.parse(line)); } catch (e2) { stats.parseErrors++; }
      });
    }
    parts.forEach(function (part) { if (isObject(part)) collect(part); });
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
  window.fetch = function (input) {
    var promise = nativeFetch.apply(this, arguments);
    if (isGraphql(input && input.url ? input.url : input)) {
      promise.then(function (response) { return response.clone().text(); }).then(function (text) {
        safely(function () { stats.graphql++; ingest(text); });
      }).catch(function () {});
    }
    return promise;
  };

  // The first few posts are inlined in the page rather than requested.
  function readEmbedded() {
    var scripts = document.querySelectorAll('script[type="application/json"]');
    for (var i = 0; i < scripts.length; i++) {
      if (seenScripts.has(scripts[i])) continue;
      seenScripts.add(scripts[i]);
      var text = scripts[i].textContent || '';
      if (text.indexOf('post_id') < 0) continue;
      stats.embedded++;
      ingest(text);
    }
  }

  function onReady() {
    safely(readEmbedded);
    if (document.querySelector('input[name="pass"]') || /^\/(login|checkpoint)/.test(location.pathname)) {
      window.NativeFeed.onLoginNeeded();
    }
  }
  document.addEventListener('DOMContentLoaded', onReady);
  window.addEventListener('load', onReady);

  // For the "send diagnostics" menu item: the shape of the latest stories, with text
  // shortened and anything resembling a token, tracking blob or signed URL removed.
  var SECRET_KEY = /track|token|encrypt|cursor|dtsg|session|signature|hash|client_id|payload|ft_ent|serialized/i;

  function skeleton(root) {
    var lines = [];
    (function visit(node, path, depth) {
      if (depth > 22) return;
      var isArray = Array.isArray(node);
      var keys = Object.keys(node);
      if (isArray) keys = keys.slice(0, 2);
      for (var i = 0; i < keys.length && lines.length < 900; i++) {
        var value = node[keys[i]];
        var here = path + (isArray ? '[' + keys[i] + ']' : '.' + keys[i]);
        if (value === null || /^__(module|is[A-Z])/.test(keys[i]) || keys[i] === 'ghl_label') continue;
        if (SECRET_KEY.test(keys[i])) continue;
        if (isObject(value)) { visit(value, here, depth + 1); continue; }
        var shown = String(value);
        if (/^https?:/.test(shown)) shown = shown.split('?')[0];
        lines.push(here + ' = ' + JSON.stringify(shown.substring(0, 60)));
      }
    })(root, '', 0);
    return lines.join('\n');
  }

  window.__ffwFeed = {
    // Facebook loads the next batch when the end of the page comes into view. Stepping
    // back first makes that happen again even when the page is already at its end.
    more: function () {
      window.scrollBy(0, -800);
      setTimeout(function () { window.scrollTo(0, document.documentElement.scrollHeight); }, 150);
    },
    diagnose: function () {
      return 'location: ' + location.origin + location.pathname + '\ntitle: ' + document.title +
        '\nstats: ' + JSON.stringify(stats) + '\n\n' + samples.map(skeleton).join('\n\n=====\n\n');
    },
  };
})();
