// Reads Facebook's pages. Runs at document start in the WebViews made by PageReader.kt and
// turns the JSON a page of www.facebook.com downloads for itself into plain objects: posts
// for FeedReader.onPosts, or comments for FeedReader.onComments. PageReader.kt says which, in
// a line put in front of this file.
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
//
// Comments are found by their type wherever they are. Which fields they carry is from
// general knowledge of Facebook's data, not from a capture, so each has several fallbacks.
(function () {
  if (window.__ffwFeed) return;

  var READS_POSTS = window.__ffwReads !== 'comments';
  var MAX_NODES = 60000;
  var sizes = {};
  var pending = {};
  var pendingTimer = null;
  var samples = [];
  var stats = { graphql: 0, embedded: 0, parseErrors: 0, stories: 0, ads: 0, failed: 0, comments: 0 };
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

  // What a comment or a post's feedback id says it belongs to: "feedback:<post>" for a post,
  // "comment:<post>_<number>" for a comment on it. Null when the id doesn't say.
  function targetOf(ref, kind) {
    if (!ref) return null;
    ref = String(ref);
    try { ref = atob(ref); } catch (e) { /* not encoded */ }
    var match = (kind === 'comment' ? /^comment:(.+)_\d+$/ : /^feedback:([^_]+)$/).exec(ref);
    return match ? match[1] : null;
  }

  function feedbackTarget(story) {
    var own = targetOf(at(story, 'feedback', 'id'), 'feedback');
    return own || find(story.comet_sections && story.comet_sections.feedback, function (key, value) {
      return key === 'id' ? targetOf(value, 'feedback') : null;
    });
  }

  // Which post's comments are wanted, as PageReader.kt put it in front of this file. A post's
  // page carries other posts too, and their comments must not be taken for this one's.
  var WANTED = window.__ffwPost || {};
  var targets = {};
  var knowsTarget = false;

  function addTarget(target) {
    if (!target) return;
    targets[target] = true;
    knowsTarget = true;
  }
  addTarget(WANTED.target);

  function isForeign(comment) {
    var target = targetOf(comment.id, 'comment');
    return knowsTarget && !!target && !targets[target] && target !== String(WANTED.id);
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

  // The best single file (picture and sound together) a video offers.
  function videoOf(media) {
    var best = null;
    var bestRank = 0;
    each(media, function (key, value) {
      var url = null;
      var rank = 0;
      if (key === 'progressive_urls' && Array.isArray(value)) {
        value.forEach(function (option) {
          var hd = at(option, 'metadata', 'quality') === 'HD';
          if (option && option.progressive_url && (hd ? 4 : 3) > bestRank) {
            best = option.progressive_url;
            bestRank = hd ? 4 : 3;
          }
        });
        return false;
      }
      if (/^(playable_url_quality_hd|browser_native_hd_url)$/.test(key)) { url = value; rank = 2; }
      if (/^(playable_url|browser_native_sd_url)$/.test(key)) { url = value; rank = 1; }
      if (typeof url === 'string' && rank > bestRank) { best = url; bestRank = rank; }
      return false;
    });
    return best && /^https:/.test(best) ? best : null;
  }

  function mediaIn(attachments) {
    var byId = {};
    var out = [];
    each(attachments, function (key, value) {
      if (!isObject(value) || !value.id || !/^(Photo|Video|Sticker)$/.test(value.__typename || '')) return;
      var picture = pictureOf(value);
      if (!picture) return;
      var known = byId[value.id];
      var isVideo = value.__typename === 'Video';
      if (known) {
        if (isVideo && !known.videoUrl) known.videoUrl = videoOf(value);
        // The same photo shows up several times, at different sizes.
        if (picture.width > known.width) {
          known.uri = picture.uri; known.width = picture.width; known.height = picture.height;
        }
        return;
      }
      byId[value.id] = {
        uri: picture.uri, width: picture.width, height: picture.height,
        video: isVideo, videoUrl: isVideo ? videoOf(value) : null,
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

  // Members of a group are linked by their activity in it; what is wanted is the profile.
  // Someone posting anonymously has none.
  function profileOf(actor) {
    if (/Anon/.test(actor.__typename || '')) return null;
    var url = actor.profile_url || actor.url;
    if (typeof url === 'string' && /^https:\/\/[^/]*facebook\.com\/./.test(url) && !/\/groups\//.test(url)) return url;
    var id = /^\d+$/.test(actor.id || '') ? actor.id : (/\/user\/(\d+)/.exec(url || '') || [])[1];
    if (id) return 'https://www.facebook.com/' + id;
    // A group nickname has no profile outside the group.
    return /^https:\/\/[^/]*facebook\.com\/groups\/[^/]+\/user\/[^/]+/.test(url || '') ? url : null;
  }

  // The group a story was posted in. Listed more than once, and only some of the copies
  // carry the picture.
  function groupOf(where) {
    var group = { name: null, picture: null, id: null };
    each(where, function (key, value) {
      if (!isObject(value) || value.__typename !== 'Group' || !value.name) return false;
      group.name = group.name || value.name;
      group.id = group.id || value.id;
      group.picture = group.picture || at(value, 'profile_picture', 'uri');
      return !!group.picture;
    });
    return group;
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
      authorUrl: profileOf(actor),
      text: (message && message.text) || '',
      media: media,
      link: media.length ? null : linkIn(attachments),
    };
  }

  // Facebook's ids for its reactions, in the order the app keeps them in (Reaction in Kotlin).
  var REACTIONS = ['1635855486666999', '1678524932434102', '613557422527858', '115940658764963',
    '478547315650144', '908563459236466', '444813342392137'];

  function reactionIndex(info) {
    var index = info ? REACTIONS.indexOf(String(info.id)) : -1;
    if (index < 0) return null;
    stats.mine = (stats.mine || 0) + 1;
    return index;
  }

  // The user's own reaction on a post. Only the first place that says anything about it counts: further
  // down are the comments' own, which would be taken for the post's when it has none.
  function myReaction(root) {
    var found = null;
    var seen = false;
    each(root, function (key, value) {
      if (seen) return true;
      if (!isObject(value) || !('viewer_feedback_reaction_info' in value)) return false;
      seen = true;
      found = reactionIndex(value.viewer_feedback_reaction_info);
      return true;
    });
    return found;
  }

  // In a group post the author's picture is often only in the header, beside the group's.
  function headerPicture(layout, name) {
    var picture = null;
    each(layout, function (key, value) {
      if (picture) return true;
      var actor = isObject(value) && Array.isArray(value.actors) ? value.actors[0] : null;
      if (actor && actor.name === name) picture = at(actor, 'profile_picture', 'uri');
      return !!picture;
    });
    return picture;
  }

  function extract(story) {
    var sections = story.comet_sections || {};
    var content = at(sections, 'content', 'story') || story;
    var post = bodyOf(content);
    var group = groupOf({ a: story.to, b: sections.context_layout });
    post.id = String(story.post_id);
    post.group = group.name;
    post.groupPicture = group.picture;
    post.groupUrl = group.id ? 'https://www.facebook.com/groups/' + group.id : null;
    post.target = feedbackTarget(story);
    post.time = at(sections, 'timestamp', 'story', 'creation_time') || story.creation_time ||
      find(sections.context_layout, function (key, value) {
        return key === 'creation_time' && typeof value === 'number' ? value : null;
      });
    post.url = content.wwwURL || story.permalink_url || at(sections, 'timestamp', 'story', 'url') || null;
    post.myReaction = myReaction(sections.feedback);
    if (!post.authorPicture) post.authorPicture = headerPicture(sections.context_layout, post.author);
    post.comments = find(sections.feedback, function (key, value) {
      return key === 'comments' && isObject(value) && typeof value.total_count === 'number' ? value.total_count : null;
    });
    var shared = content.attached_story || story.attached_story;
    if (shared) {
      post.shared = bodyOf(shared);
      // Enough to open it as a post of its own.
      post.shared.id = shared.post_id ? String(shared.post_id) : null;
      post.shared.url = shared.wwwURL || shared.permalink_url ||
        (shared.post_id ? 'https://www.facebook.com/' + shared.post_id : null);
      post.shared.target = feedbackTarget(shared);
      post.shared.time = shared.creation_time || null;
      var sharedGroup = groupOf({ to: shared.to });
      post.shared.group = sharedGroup.name;
      post.shared.groupPicture = sharedGroup.picture;
      post.shared.groupUrl = sharedGroup.id ? 'https://www.facebook.com/groups/' + sharedGroup.id : null;
      if (!post.shared.author && !post.shared.text && !post.shared.media.length) post.shared = null;
    }
    return post;
  }

  function flush() {
    pendingTimer = null;
    var posts = Object.keys(pending).map(function (id) { return pending[id]; });
    pending = {};
    if (posts.length) window.FeedReader.onPosts(JSON.stringify(posts));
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
    if (!post.author) { stats.failed++; return; }
    if (!post.time) stats.noTime = (stats.noTime || 0) + 1;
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

  // A comment goes by several ids. The number is the one they have in common: it is
  // legacy_fbid, it ends the decoded "comment:<post>_<number>" and "feedback:<post>_<number>"
  // ids, and it (or the encoded id) is the comment_id of links.
  function numberIn(ref) {
    if (!ref) return null;
    ref = String(ref);
    if (/^\d+$/.test(ref)) return ref;
    try { ref = atob(ref); } catch (e) { /* not encoded */ }
    var match = /_(\d+)$/.exec(ref);
    return match ? match[1] : null;
  }

  function keyOf(comment) {
    return numberIn(comment.legacy_fbid) || numberIn(comment.id) || String(comment.id || '');
  }

  // {comment, reply} for a link to a comment, reply being null for a top-level one.
  function commentLink(url) {
    try {
      var params = new URL(url, location.origin).searchParams;
      var comment = params.get('comment_id');
      if (!comment) return null;
      var reply = params.get('reply_comment_id');
      return { comment: numberIn(comment) || comment, reply: reply ? numberIn(reply) || reply : null };
    } catch (e) { return null; }
  }

  function countOf(value) {
    if (!isObject(value)) return null;
    var count = [value.count, value.total_count, value.count_reduced].filter(function (c) {
      return typeof c === 'number' || /^\d+$/.test(c || '');
    })[0];
    return count === undefined ? null : Number(count);
  }

  var sentComments = {};
  var pendingComments = [];
  var commentTimer = null;

  function flushComments() {
    commentTimer = null;
    var list = pendingComments.map(function (key) { return sentComments[key]; });
    pendingComments = [];
    if (list.length) window.FeedReader.onComments(JSON.stringify(list));
  }

  function isComment(node) {
    return node.__typename === 'Comment' && isObject(node.author) && !!node.author.name &&
      ('body' in node || 'preferred_body' in node || 'attachments' in node);
  }

  function acceptComment(node, parent) {
    var key = keyOf(node);
    if (!key) return;
    if (isForeign(node)) {
      stats.foreign = (stats.foreign || 0) + 1;
      return;
    }
    if (!sentComments[key]) {
      stats.comments++;
      samples.unshift(node);
      samples.length = Math.min(samples.length, 3);
    }
    var direct = node.comment_direct_parent || node.comment_parent;
    var fromLink = find(node.feedback, function (name, value) {
      if (typeof value !== 'string' || value.indexOf('reply_comment_id') < 0) return null;
      var link = commentLink(value);
      return link && link.reply === key ? link.comment : null;
    });
    var parentKey = (direct && keyOf(direct)) || fromLink || parent;
    var attachments = node.attachments || [];
    var media = mediaIn(attachments);
    var feedback = node.feedback || {};
    var fresh = {
      id: key,
      parent: parentKey && parentKey !== key ? parentKey : null,
      author: node.author.name,
      authorUrl: profileOf(node.author),
      authorPicture: find(node.author, function (name, value) {
        return /^profile_picture/.test(name) && isObject(value) && value.uri ? value.uri : null;
      }),
      text: at(node, 'body', 'text') || at(node, 'preferred_body', 'text') || '',
      media: media,
      link: media.length ? null : linkIn(attachments),
      time: node.created_time || find(node.comment_action_links, function (name, value) {
        return name === 'created_time' && typeof value === 'number' ? value : null;
      }),
      myReaction: reactionIndex(feedback.viewer_feedback_reaction_info),
      replies: countOf(feedback.replies_fields) || countOf(feedback.replies_connection) ||
        (typeof feedback.total_reply_count === 'number' ? feedback.total_reply_count : null),
    };
    // A thinner copy must not take away what a fuller one brought.
    var known = sentComments[key];
    if (known) {
      Object.keys(fresh).forEach(function (name) {
        var value = fresh[name];
        if (value === null || value === '' || (Array.isArray(value) && !value.length)) fresh[name] = known[name];
      });
      if (JSON.stringify(known) === JSON.stringify(fresh)) return;
    }
    sentComments[key] = fresh;
    if (pendingComments.indexOf(key) < 0) pendingComments.push(key);
    if (!commentTimer) commentTimer = setTimeout(flushComments, 100);
  }

  // Unlike posts, comments nest: replies sit inside the comment they answer, or arrive
  // later under that comment's Feedback object.
  function collectComments(root) {
    var stack = [[root, null]];
    while (stack.length) {
      var item = stack.pop();
      var node = item[0];
      var parent = item[1];
      if (isComment(node)) {
        safely(function () { acceptComment(node, parent); });
        parent = keyOf(node);
      } else if (isObject(node.replies_connection) && node.id) {
        parent = numberIn(node.id) || parent;
      }
      var keys = Object.keys(node);
      for (var k = keys.length - 1; k >= 0; k--) {
        if (/^comment_(direct_)?parent$/.test(keys[k])) continue;
        if (isObject(node[keys[k]])) stack.push([node[keys[k]], parent]);
      }
    }
  }

  // The wanted post's own story, where the page has it, says which comments are its own.
  function learnTarget(root) {
    each(root, function (key, value) {
      if (isObject(value) && value.__typename === 'Story' && String(value.post_id) === String(WANTED.id)) {
        safely(function () { addTarget(feedbackTarget(value)); });
      }
      return false;
    });
  }

  function read(root) {
    if (READS_POSTS) {
      collect(root);
      return;
    }
    learnTarget(root);
    collectComments(root);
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
    parts.forEach(function (part) { if (isObject(part)) read(part); });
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
          else if (xhr.responseType === 'json' && isObject(xhr.response)) read(xhr.response);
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
      if (text.indexOf(READS_POSTS ? 'post_id' : '"Comment"') < 0) continue;
      stats.embedded++;
      ingest(text);
    }
  }

  function onReady() {
    safely(readEmbedded);
    if (document.querySelector('input[name="pass"]') || /^\/(login|checkpoint)/.test(location.pathname)) {
      window.FeedReader.onLoginNeeded();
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

  // Further comments come only when Facebook's own "view more" is pressed. These have to
  // name exactly that: the buttons next to them like, answer and report.
  var ASKS_TO_SEE = /^(view|see|show|load|δείτε|δες|προβολή|εμφάνιση)\s/i;
  var NAMES_COMMENTS = /comment|σχόλι|σχολί/i;
  var NAMES_REPLIES = /repl(y|ies)|απ[αά]ντ[ηή]σ/i;
  var COUNTS_REPLIES = /(^|·\s*)\d+\s+(repl(y|ies)|απ[αά]ντ[ηή]σ)\S*$/i;

  function buttonText(button) { return (button.textContent || '').replace(/\s+/g, ' ').trim(); }

  function asksForComments(text) {
    return text.length < 80 && ASKS_TO_SEE.test(text) && NAMES_COMMENTS.test(text);
  }

  function asksForReplies(text) {
    return text.length < 120 && ((ASKS_TO_SEE.test(text) && NAMES_REPLIES.test(text)) || COUNTS_REPLIES.test(text));
  }

  function buttonsIn(root, wanted) {
    return Array.prototype.filter.call(root.querySelectorAll('[role="button"]:not(a[href])'), function (button) {
      return wanted(buttonText(button));
    });
  }

  // The comment orders, by the start of their names. The default one leaves comments out.
  var ORDERS = {
    relevant: /^(most relevant|top comments|πιο σχετικ|κορυφαία)/i,
    newest: /^(newest|most recent|πιο πρόσφατ|νεότερ|πιο νέ)/i,
    all: /^(all comments|όλα τα σχόλια)/i,
  };

  function orderButton() {
    return buttonsIn(document, function (text) {
      return text.length < 30 && Object.keys(ORDERS).some(function (name) { return ORDERS[name].test(text); });
    })[0];
  }

  function pickOrder(name, attemptsLeft) {
    var items = Array.prototype.slice.call(document.querySelectorAll('[role="menuitem"], [role="menuitemradio"]'));
    var wanted = items.filter(function (item) { return ORDERS[name].test(buttonText(item)); })[0];
    if (wanted) wanted.click();
    else if (attemptsLeft > 0) setTimeout(function () { pickOrder(name, attemptsLeft - 1); }, 100);
  }

  window.__ffwFeed = {
    // "done" once the page is in that order; otherwise ask again a little later.
    order: function (name) {
      var button = orderButton();
      if (!button) return 'no button';
      if (ORDERS[name].test(buttonText(button))) return 'done';
      if (!document.querySelector('[role="menu"]')) button.click();
      pickOrder(name, 8);
      return 'switching';
    },
    moreComments: function () {
      window.scrollTo(0, document.documentElement.scrollHeight);
      var buttons = buttonsIn(document, asksForComments);
      if (buttons.length) buttons[buttons.length - 1].click();
    },
    // Climbs from the comment until something around it holds its "view replies" button,
    // giving up before reaching anything that belongs to another comment as well.
    replies: function (id) {
      var links = document.querySelectorAll('a[href*="comment_id="]');
      for (var i = 0; i < links.length; i++) {
        var link = commentLink(links[i].href);
        if (!link || link.comment !== id) continue;
        for (var node = links[i].parentElement; node && node !== document.body; node = node.parentElement) {
          var foreign = Array.prototype.some.call(node.querySelectorAll('a[href*="comment_id="]'), function (other) {
            var target = commentLink(other.href);
            return target && target.comment !== id;
          });
          if (foreign) break;
          var buttons = buttonsIn(node, asksForReplies);
          if (buttons.length) {
            buttons.forEach(function (button) { button.click(); });
            return;
          }
        }
      }
    },
    // Facebook loads the next batch when the end of the page comes into view. Stepping
    // back first makes that happen again even when the page is already at its end.
    more: function () {
      window.scrollBy(0, -800);
      setTimeout(function () { window.scrollTo(0, document.documentElement.scrollHeight); }, 150);
    },
    diagnose: function () {
      return 'location: ' + location.origin + location.pathname + '\ntitle: ' + document.title +
        '\nstats: ' + JSON.stringify(stats) +
        (READS_POSTS ? '' : '\nwanted: ' + JSON.stringify(WANTED) + ' targets: ' + Object.keys(targets).join(',')) +
        (READS_POSTS ? '' : '\nbuttons: ' + JSON.stringify(buttonsIn(document, function (text) {
          return text.length > 0 && text.length < 60;
        }).slice(0, 60).map(buttonText))) + '\n\n' + samples.map(skeleton).join('\n\n=====\n\n');
    },
  };
})();
