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

  var READS_NOTIFICATIONS = window.__ffwReads === 'notifications';
  // A page of search results: posts like any other, and the groups, pages and people found.
  var SEARCHES = window.__ffwReads === 'search';
  var READS_POSTS = window.__ffwReads !== 'comments' && !READS_NOTIFICATIONS;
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
  // For the diagnostics only: which post each story and comment of this page says it is.
  var seenStories = {};
  var seenComments = {};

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

  // The names and hashtags in a text. Facebook counts characters with an emoji as one (from
  // a capture); the app's strings count it as two or more, so the places are converted.
  function linksIn(text, holders) {
    var ranges = null;
    holders.forEach(function (holder) {
      if (!ranges && holder && holder.text === text && Array.isArray(holder.ranges) && holder.ranges.length) ranges = holder.ranges;
    });
    var characters = Array.from(text || '');
    return (ranges || []).map(function (range) {
      var entity = range.entity || {};
      var end = range.offset + range.length;
      if (typeof entity.url !== 'string' || !(range.length > 0) || end > characters.length) return null;
      return {
        start: characters.slice(0, range.offset).join('').length,
        end: characters.slice(0, end).join('').length,
        url: unwrap(entity.url),
        kind: entity.__typename || '',
      };
    }).filter(function (link) { return link && link.url; });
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
    var messages = [content.message];
    each(content.comet_sections, function (key, value) {
      if (key === 'message' && isObject(value) && value.text) messages.push(value);
      return false;
    });
    var message = content.message || find(content.comet_sections, function (key, value) {
      return key === 'message' && isObject(value) && value.text ? value : null;
    });
    return {
      author: actor.name || null,
      authorPicture: at(actor, 'profile_picture', 'uri'),
      authorUrl: profileOf(actor),
      text: (message && message.text) || '',
      textLinks: message ? linksIn(message.text, messages) : [],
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
    post.reactionKnown = !!find(sections.feedback, function (key, value) {
      return isObject(value) && 'viewer_feedback_reaction_info' in value ? true : null;
    });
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

  // The top-level comment a loaded one is under, or itself.
  function threadOf(key) {
    for (var i = 0; i < 10; i++) {
      var parent = sentComments[key] && sentComments[key].parent;
      if (!parent) break;
      key = parent;
    }
    return key;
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
    var target = targetOf(node.id, 'comment') || 'unreadable';
    seenComments[target] = seenComments[target] || {};
    seenComments[target][key] = true;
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
      // The menu beside one's own is called "Edit, delete or report this" (from a capture).
      mine: /^(edit|επεξεργασία)/i.test(node.comment_menu_tooltip || ''),
      post: targetOf(node.id, 'comment'),
      parent: parentKey && parentKey !== key ? parentKey : null,
      author: node.author.name,
      authorUrl: profileOf(node.author),
      authorPicture: find(node.author, function (name, value) {
        return /^profile_picture/.test(name) && isObject(value) && value.uri ? value.uri : null;
      }),
      text: at(node, 'body', 'text') || at(node, 'preferred_body', 'text') || '',
      textLinks: linksIn(at(node, 'body', 'text') || at(node, 'preferred_body', 'text'),
        [node.body, node.preferred_body, node.body_renderer]),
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
    if (WANTED_REEL && fresh.post) {
      reelTarget = reelTarget || fresh.post;
      if (fresh.post === reelTarget) fresh.post = WANTED_REEL;
    }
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

  // The post itself as its page has it now: its text, count and reaction may have changed.
  var toldSize = 0;

  function tellPost(story) {
    // Opened from an address with a "pfbid": that is what the post's feedback id says too
    // (from a capture), and gives away its number.
    if (WANTED.target && String(story.post_id) !== String(WANTED.id) && feedbackTarget(story) === WANTED.target) {
      WANTED.id = String(story.post_id);
    }
    if (String(story.post_id) !== String(WANTED.id) || !at(story, 'comet_sections', 'content', 'story')) return;
    var size = JSON.stringify(story).length;
    if (size <= toldSize) return;
    toldSize = size;
    var post = extract(story);
    if (post.author) window.FeedReader.onPosts(JSON.stringify([post]));
  }

  // Who is signed in, as "current_actor" says (from a capture).
  var viewer = null;

  function noteStories(root) {
    each(root, function (key, value) {
      if (!viewer && key === 'current_actor' && isObject(value) && value.name) {
        viewer = { name: value.name, picture: at(value, 'profile_picture_depth_0', 'uri') };
      }
      if (isObject(value) && value.__typename === 'Story' && value.post_id) {
        safely(function () {
          seenStories[value.post_id] = feedbackTarget(value) || seenStories[value.post_id] || null;
          tellPost(value);
        });
      }
      return false;
    });
  }

  function read(root) {
    if (READS_NOTIFICATIONS) {
      collectNotifications(root);
      return;
    }
    if (READS_POSTS) {
      if (SEARCHES) collectFound(root);
      collect(root);
      return;
    }
    noteStories(root);
    if (WANTED_PHOTO) notePhoto(root);
    if (WANTED_REEL) noteReel(root);
    collectComments(root);
  }

  // The groups, pages and people of a page of results (names as in a capture).
  var foundSources = {};

  function collectFound(root) {
    var before = Object.keys(foundSources).length;
    each(root, function (key, value) {
      if (!isObject(value) || value.__typename !== 'SearchProfileViewModel') return false;
      var profile = value.profile || {};
      var url = profile.url || profile.profile_url;
      if (!profile.id || !profile.name || typeof url !== 'string' || foundSources[profile.id]) return false;
      foundSources[profile.id] = {
        order: ++foundCount, name: profile.name, url: url, group: profile.__typename === 'Group',
        picture: at(profile, 'profile_picture', 'uri'),
        detail: at(value, 'primary_snippet_text_with_entities', 'text') || (value.meta_snippet_configs || []).map(function (snippet) {
          return at(snippet, 'text_with_entities', 'text');
        }).filter(Boolean).join(' · ') || null,
      };
      return false;
    });
    var ids = Object.keys(foundSources);
    stats.found = ids.length;
    if (ids.length === before) return;
    // Numbers as keys lose their order, so each says when it came.
    window.FeedReader.onFound(JSON.stringify(ids.map(function (id) { return foundSources[id]; })
      .sort(function (a, b) { return a.order - b.order; })));
  }
  var foundCount = 0;

  // A photo opened on its own, with its own comments. The names under "owner" and
  // "message" are not from a capture; without them there is still the picture.
  var WANTED_PHOTO = /\/photo(\.php)?\/?$/.test(String(WANTED.url || '').split('?')[0]) ? String(WANTED.id) : null;
  var photo = { picture: null, author: null, authorPicture: null, authorUrl: null, text: '', time: null, sent: '' };

  function notePhoto(root) {
    each(root, function (key, value) {
      if (!isObject(value) || String(value.id) !== WANTED_PHOTO) return false;
      safely(function () {
        var picture = pictureOf(value);
        if (picture && (!photo.picture || picture.width > photo.picture.width)) photo.picture = picture;
        var owner = isObject(value.owner) ? value.owner : null;
        if (owner && owner.name) {
          photo.author = photo.author || owner.name;
          photo.authorPicture = photo.authorPicture || at(owner, 'profile_picture', 'uri');
          photo.authorUrl = photo.authorUrl || profileOf(owner);
        }
        photo.text = photo.text || at(value, 'message', 'text') || '';
        photo.time = photo.time || (typeof value.created_time === 'number' ? value.created_time : null);
      });
      return false;
    });
    if (!photo.picture) return;
    var post = { id: WANTED_PHOTO, url: WANTED.url, author: photo.author || 'Φωτογραφία', authorPicture: photo.authorPicture,
      authorUrl: photo.authorUrl, text: photo.text, textLinks: [], link: null, time: photo.time, comments: null, group: null,
      media: [{ uri: photo.picture.uri, width: photo.picture.width, height: photo.picture.height, video: false, videoUrl: null }],
      myReaction: null, reactionKnown: false, target: null };
    var told = JSON.stringify(post);
    if (told === photo.sent) return;
    photo.sent = told;
    window.FeedReader.onPosts(JSON.stringify([post]));
  }

  // A reel known only by its address, as from a notification. The video says who owns it and
  // the owner's name is elsewhere under the same id; its count and the user's reaction are on
  // its buttons (all from a capture). Its caption was not in one: taken from the smallest
  // thing that holds this video, no other, and a message.
  var WANTED_REEL = (/\/reel\/(\d+)/.exec(String(WANTED.url || '')) || [])[1];
  if (WANTED_REEL !== String(WANTED.id)) WANTED_REEL = null;
  var reel = { video: null, videoUrl: null, picture: null, owner: null, text: '', textLinks: [], time: null, sent: '' };
  var people = {};
  // What the comments of this reel say they are on: a number that is not the video's.
  var reelTarget = null;

  function noteReel(root) {
    each(root, function (key, value) {
      if (!isObject(value)) return false;
      if (value.__typename === 'User' && value.id && value.name) {
        var known = people[value.id] = people[value.id] || {};
        known.name = value.name;
        known.picture = known.picture || at(value, 'displayPicture', 'uri') || at(value, 'profile_picture', 'uri');
        known.url = known.url || profileOf(value);
      }
      if (value.__typename === 'Video' && String(value.id) === WANTED_REEL) {
        reel.video = { width: value.width || (reel.video || {}).width || 0, height: value.height || (reel.video || {}).height || 0 };
        reel.videoUrl = reel.videoUrl || videoOf(value);
        reel.picture = reel.picture || (pictureOf(value) || {}).uri || value.first_frame_thumbnail || null;
        reel.owner = reel.owner || at(value, 'owner', 'id');
      }
      return false;
    });
    safely(function () { noteCaption(root); });
    tellReel();
  }

  function noteCaption(root) {
    if (reel.text) return;
    (function look(node, depth) {
      var held = { ours: false, other: false };
      if (depth > 60) return held;
      if (node.__typename === 'Video' && node.id) held[String(node.id) === WANTED_REEL ? 'ours' : 'other'] = true;
      Object.keys(node).forEach(function (key) {
        if (!isObject(node[key])) return;
        var inside = look(node[key], depth + 1);
        held.ours = held.ours || inside.ours;
        held.other = held.other || inside.other;
      });
      if (held.ours && !held.other && !reel.text) {
        var message = find(node, function (key, value) { return key === 'message' && isObject(value) && value.text ? value : null; });
        if (message) {
          reel.text = message.text;
          reel.textLinks = linksIn(message.text, [message]);
        }
        reel.time = reel.time || find(node, function (key, value) { return key === 'creation_time' && typeof value === 'number' ? value : null; });
      }
      return held;
    })(root, 0);
  }

  function tellReel() {
    var owner = people[reel.owner];
    if (!reel.picture || !owner) return;
    var button = reactButton(null);
    var given = button ? reactionShown(labelOf(button)) : null;
    var counted = ofWantedPost(all(document, '[role="button"]').filter(function (b) { return shown(b) && OPENS_BOX.test(labelOf(b)); }));
    var count = counted && /,\s*(\d+)\s+comment/i.exec(counted.getAttribute('aria-label') || '');
    var post = { id: WANTED_REEL, url: WANTED.url, author: owner.name, authorPicture: owner.picture, authorUrl: owner.url,
      text: reel.text, textLinks: reel.textLinks, link: null, time: reel.time, comments: count ? Number(count[1]) : null, group: null,
      media: [{ uri: reel.picture, width: reel.video.width, height: reel.video.height, video: true, videoUrl: reel.videoUrl }],
      myReaction: given >= 0 ? given : null, reactionKnown: given !== null, target: null };
    var told = JSON.stringify(post);
    if (told === reel.sent) return;
    reel.sent = told;
    window.FeedReader.onPosts(JSON.stringify([post]));
  }
  // The buttons come later than the data.
  if (WANTED_REEL) [1500, 3500, 7000].forEach(function (ms) { setTimeout(function () { safely(tellReel); }, ms); });

  // How many notifications are new, as Facebook's own bell has it on the page of the feed.
  // Not seen in a capture with any: the bell's name, else the "(3)" before the page's title.
  var unread = -1;

  function bells() {
    return all(document, '[aria-label^="Notifications"], [aria-label^="Ειδοποιήσεις"], a[href*="/notifications"]').map(function (e) {
      return (e.getAttribute('aria-label') || '') + '|' + buttonText(e).slice(0, 20);
    });
  }

  function noteUnread() {
    var found = null;
    bells().forEach(function (bell) {
      var number = /(?:^|\D)(\d{1,3})(?:\D|$)/.exec(bell);
      if (number && found === null) found = Number(number[1]);
    });
    if (found === null) {
      var title = /^\((\d{1,3})\+?\)/.exec(document.title);
      found = title ? Number(title[1]) : 0;
    }
    if (found === unread) return;
    unread = found;
    window.FeedReader.onUnread(found);
  }
  if (READS_POSTS) setInterval(function () { safely(noteUnread); }, 3000);

  // ---- Notifications: from the data (names as in a capture), and as a fallback from the
  // page's links that carry a "notif_id".
  var notifications = {};
  var notificationTimer = null;
  var notificationShapes = {};

  function tellNotifications() {
    if (notificationTimer) return;
    notificationTimer = setTimeout(function () {
      notificationTimer = null;
      window.FeedReader.onNotifications(JSON.stringify(Object.keys(notifications).map(function (id) { return notifications[id]; })));
    }, 150);
  }

  function param(url, name) {
    try { return new URL(url, location.origin).searchParams.get(name); } catch (e) { return null; }
  }

  function collectNotifications(root) {
    each(root, function (key, value) {
      if (!isObject(value) || Array.isArray(value)) return false;
      var names = Object.keys(value);
      if (/notif/i.test(value.__typename || '') || names.some(function (n) { return /^notif_|seen_state/.test(n); })) {
        var shape = (value.__typename || '?') + ': ' + names.slice(0, 30).join(',');
        notificationShapes[shape] = (notificationShapes[shape] || 0) + 1;
        if (Object.keys(notificationShapes).length <= 40 && samples.length < 4) samples.push(value);
      }
      var text = at(value, 'body', 'text') || at(value, 'title', 'text');
      var url = value.url;
      if (typeof text !== 'string' || typeof url !== 'string') return false;
      if (!('seen_state' in value) && !value.notif_id && !param(url, 'notif_id') && !/notif/i.test(value.__typename || '')) return false;
      var id = String(param(url, 'notif_id') || value.notif_id || value.id || url);
      stats.notifications = (stats.notifications || 0) + (notifications[id] ? 0 : 1);
      notifications[id] = {
        id: id, text: text, url: url, order: notifications[id] ? notifications[id].order : Object.keys(notifications).length,
        unread: /UNREAD/.test(value.seen_state || ''),
        time: find({ t: value.creation_time, n: value.notif_time, p: value.timestamp }, function (k, v) {
          return typeof v === 'number' && v > 1400000000 && v < 4000000000 ? v : null;
        }),
        picture: find(value, function (k, v) {
          return /image|picture|photo/i.test(k) && isObject(v) && /^https:/.test(v.uri || '') ? v.uri : null;
        }),
        from: 'data',
      };
      tellNotifications();
      return false;
    });
  }

  function notificationsOnPage() {
    Array.prototype.forEach.call(document.querySelectorAll('a[href*="notif_id="]'), function (anchor) {
      var id = param(anchor.href, 'notif_id');
      var text = buttonText(anchor);
      if (!id || !text || (notifications[id] && notifications[id].from === 'data')) return;
      var image = anchor.querySelector('image');
      var known = notifications[id];
      if (known && known.text === text) return;
      notifications[id] = {
        id: id, text: text.replace(/^unread\s*/i, ''), url: anchor.href, time: null, from: 'page',
        order: known ? known.order : Object.keys(notifications).length,
        unread: /^unread/i.test(text),
        picture: image && (image.getAttribute('xlink:href') || image.getAttribute('href')),
      };
      tellNotifications();
    });
  }
  if (READS_NOTIFICATIONS) setInterval(function () { safely(notificationsOnPage); }, 1500);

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

  // Facebook's answers to the requests that react and comment, counted by kind.
  var answers = { react: { ok: 0, failed: 0 }, comment: { ok: 0, failed: 0 }, edit: { ok: 0, failed: 0 },
    remove: { ok: 0, failed: 0 } };

  var mutations = [];
  var sent = 0;

  function mutationIn(body) {
    var name = null;
    safely(function () {
      if (!body) return;
      if (typeof body === 'string') name = new URLSearchParams(body).get('fb_api_req_friendly_name');
      else if (body.get) name = body.get('fb_api_req_friendly_name');
    });
    if (!name || !/Mutation$/.test(name)) return null;
    // Never let the record get in the way of the request itself.
    safely(function () {
      if (mutations.length < 40) mutations.push(name);
      var variables = typeof body === 'string' ? new URLSearchParams(body).get('variables') : body.get('variables');
      var chosen = /feedback_reaction_id\W+(\d+)/.exec(String(variables));
      note('sends ' + name + (chosen ? ' ' + chosen[1] : ''));
    });
    if (/Comment/.test(name) && /Delete/.test(name)) return 'remove';
    if (/Comment/.test(name) && /Edit|Update/.test(name)) return 'edit';
    if (/FeedbackReact/.test(name)) { sent++; return 'react'; }
    return /CreateComment|CommentCreate/.test(name) ? 'comment' : null;
  }

  function answered(kind, status, text) {
    var ok = status === 200 && !/"errors"\s*:\s*\[/.test(text || '');
    answers[kind][ok ? 'ok' : 'failed']++;
    note('answer ' + status + (ok ? ' ok' : ' refused'));
  }

  var uploads = { started: 0, finished: 0, failed: 0 };

  function carriesFile(body) {
    if (!body) return false;
    if (body instanceof Blob) return true;
    if (!(body instanceof FormData)) return false;
    var found = false;
    body.forEach(function (value) { if (value instanceof Blob) found = true; });
    return found;
  }

  function uploaded(status) {
    if (status >= 200 && status < 300) uploads.finished++; else uploads.failed++;
    note('upload ' + status);
  }

  var nativeSend = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.send = function (body) {
    var kind = mutationIn(body);
    safely(function () {
      if (!attaching || !carriesFile(body)) return;
      uploads.started++;
      this.addEventListener('loadend', function () { uploaded(this.status); });
    }.bind(this));
    if (kind) {
      this.addEventListener('loadend', function () {
        var xhr = this;
        safely(function () {
          var text = xhr.responseType === '' || xhr.responseType === 'text'
            ? xhr.responseText : JSON.stringify(xhr.response);
          answered(kind, xhr.status, text);
        });
      });
    }
    return nativeSend.apply(this, arguments);
  };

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
    if (attaching && carriesFile(arguments[1] && arguments[1].body)) {
      uploads.started++;
      promise.then(function (response) { uploaded(response.status); }, function () { uploaded(0); });
    }
    var kind = mutationIn(arguments[1] && arguments[1].body);
    if (kind) {
      promise.then(function (response) {
        return response.clone().text().then(function (text) { answered(kind, response.status, text); });
      }).catch(function () { answered(kind, 0, ''); });
    }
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
      var worth = (SEARCHES && text.indexOf('SearchProfileViewModel') >= 0) || (READS_NOTIFICATIONS ? /notif/i.test(text)
        : text.indexOf('post_id') >= 0 || (!READS_POSTS && (text.indexOf('"Comment"') >= 0 || text.indexOf(WANTED.id) >= 0)));
      if (!worth) continue;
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
    return buttonsIn(scope(), function (text) {
      return text.length < 30 && Object.keys(ORDERS).some(function (name) { return ORDERS[name].test(text); });
    })[0];
  }

  function pickOrder(name, attemptsLeft) {
    var items = Array.prototype.slice.call(document.querySelectorAll('[role="menuitem"], [role="menuitemradio"]'));
    var wanted = items.filter(function (item) { return ORDERS[name].test(buttonText(item)); })[0];
    if (wanted) wanted.click();
    else if (attemptsLeft > 0) setTimeout(function () { pickOrder(name, attemptsLeft - 1); }, 100);
  }

  // ---- Reacting and writing, by pressing Facebook's own buttons on the post's page.
  // Every step refuses when it can't tell which button is meant: pressing the wrong one
  // would react or write somewhere else. Success is only Facebook's answer to the request
  // the press sends.

  var REACTION_NAMES = [/^(like|μου αρέσει)$/i, /^(love|υπέροχο)$/i, /^(care|νοιάζομαι)$/i,
    /^(haha|χαχα)$/i, /^(wow|ουάου)$/i, /^(sad|λυπάμαι)$/i, /^(angry|έξαλλος.*)$/i];
  var REMOVES = /^(remove|αφαίρεση|κατάργηση)\s+/i;
  var REPLY_BUTTON = /^(reply|απάντηση|απαντήστε)$/i;
  // In some groups a post is a question and its box says "Write an answer…" (from a capture).
  var COMMENT_BOX = /comment|answer|σχόλι|σχολί/i;
  var REPLY_BOX = /reply|απάντ|απαντ/i;
  var SEND_BUTTON = /^(post (comment|answer)|δημοσίευση σχολίου)$/i;
  var OPENS_BOX = /^(comment|comment on .+|leave a comment|σχόλιο|σχολιάστε)$/i;

  var action = 'idle';

  // On a reel the names carry a count, "Remove Like, 2.5K reactions" (from a capture).
  function labelOf(element) {
    return (element.getAttribute('aria-label') || buttonText(element)).trim().replace(/,\s*\d.*$/, '');
  }

  function all(root, selector) { return Array.prototype.slice.call(root.querySelectorAll(selector)); }

  function shown(element) { return element.getClientRects().length > 0; }

  function reactionOf(text) {
    var name = text.replace(REMOVES, '');
    for (var i = 0; i < REACTION_NAMES.length; i++) if (REACTION_NAMES[i].test(name)) return i;
    return -1;
  }

  // What a like button says about the user's reaction: its number, -1 for none, or null
  // for a button that is something else. On a comment or reel it is called "Like", on a
  // post "React with Like to <name>'s post" (both from captures); with a reaction given,
  // "Remove Love", on a post presumably followed by the same tail.
  function reactionShown(text) {
    if (REMOVES.test(text)) {
      var word = /^\S+\s+(\S+)/.exec(text);
      var given = reactionOf(text);
      if (given < 0 && word) given = reactionOf(word[1]);
      return given >= 0 ? given : null;
    }
    return reactionOf(text) === 0 || /^react with like\b/i.test(text) ? -1 : null;
  }

  function linkedComment(anchor) {
    var link = commentLink(anchor.href);
    return link && (link.reply || link.comment);
  }

  // The article Facebook draws one comment in.
  function articleOf(key) {
    var anchors = all(document, '[role="article"] a[href*="comment_id="]');
    for (var i = 0; i < anchors.length; i++) {
      if (linkedComment(anchors[i]) === key) return anchors[i].closest('[role="article"]');
    }
    return null;
  }

  // A post's article holds its comments', so links to comments don't tell them apart. What
  // does is the label, or a "Reply" of its own.
  function isInComment(element) {
    var article = element.closest('[role="article"]');
    if (!article) return false;
    return /^(comment|reply|σχόλιο|απάντηση)/i.test(article.getAttribute('aria-label') || '') ||
      all(article, '[role="button"]').some(function (button) {
        return button.closest('[role="article"]') === article && REPLY_BUTTON.test(labelOf(button));
      });
  }

  // A post opens as a dialog in a dialog, over the home feed with its own posts, buttons and
  // comments (from a capture). The inner one is the post.
  function scope() {
    var dialogs = all(document, '[role="dialog"]').filter(function (dialog) {
      return shown(dialog) && dialog.querySelector('[role="article"], [role="textbox"]');
    });
    var inner = dialogs.filter(function (dialog) {
      return !dialogs.some(function (other) { return other !== dialog && dialog.contains(other); });
    });
    return inner.length === 1 ? inner[0] : document;
  }

  var POST_LINK = /\/(posts|permalink|videos|photos?|reel)[\/.]|story_fbid=|[?&]fbid=|[?&]v=/;

  // What tells this post's links from another's.
  function marksOfPost() {
    var marks = [WANTED.id];
    safely(function () {
      var url = new URL(WANTED.url);
      ['story_fbid', 'fbid', 'v'].forEach(function (name) { marks.push(url.searchParams.get(name)); });
      marks.push(url.pathname.replace(/\/$/, '').split('/').pop());
    });
    return marks.filter(function (mark) { return mark && mark.length > 6 && !/\.php$/.test(mark); });
  }

  // Whether the nearest links to a post around [element] are to the wanted one: true, false,
  // or null when there are none to go by. A comment's link names the post it is on, as
  // "comment:<post>_<number>" (from a capture).
  function besideWanted(element, marks, candidates) {
    for (var node = element.parentElement; node && node !== document.body; node = node.parentElement) {
      var ours = false;
      var other = false;
      all(node, 'a[href]').forEach(function (anchor) {
        var ref = /[?&]comment_id=([^&]+)/.exec(anchor.href);
        var post = ref && targetOf(decodeURIComponent(ref[1]), 'comment');
        if (post) {
          if (post === String(WANTED.id)) ours = true; else other = true;
        } else if (marks.some(function (mark) { return anchor.href.indexOf(mark) >= 0; })) {
          ours = true;
        } else if (!ref && POST_LINK.test(anchor.href)) {
          other = true;
        }
      });
      // Reached a part of the page that holds another post's button as well.
      if (candidates.some(function (c) { return c !== element && node.contains(c); })) return ours || other ? false : null;
      if (ours) return true;
      if (other) return false;
    }
    return null;
  }

  function onScreen(element) {
    var box = element.getBoundingClientRect();
    return box.width > 0 && box.bottom > 0 && box.right > 0 && box.top < window.innerHeight && box.left < window.innerWidth;
  }

  function isItsReel(marks) {
    return /^\/reel\//.test(location.pathname) &&
      marks.some(function (mark) { return location.pathname.indexOf(mark) >= 0; });
  }

  function isItsDialog(dialog, marks) {
    var has = function (address) { return marks.some(function (mark) { return address.indexOf(mark) >= 0; }); };
    return has(location.href) && all(dialog, 'a[href]').some(function (anchor) { return has(anchor.href); });
  }

  // The one candidate that belongs to the wanted post, or nothing: a wrong press is worse
  // than none.
  function ofWantedPost(candidates) {
    var marks = marksOfPost();
    // The reel in the address comes first, the next one starts below it and is often on
    // screen too (from a capture). Nothing here scrolls, so that order holds.
    if (isItsReel(marks)) return candidates.filter(onScreen)[0] || null;
    // The page's address is the post's and so are the links in the dialog it opened.
    var dialog = scope();
    if (dialog !== document && candidates.length === 1 && dialog.contains(candidates[0]) && isItsDialog(dialog, marks)) {
      return candidates[0];
    }
    var verdicts = candidates.map(function (c) { return besideWanted(c, marks, candidates); });
    var sure = candidates.filter(function (c, index) { return verdicts[index] === true; });
    if (sure.length === 1) return sure[0];
    return !sure.length && candidates.length === 1 && verdicts[0] === null ? candidates[0] : null;
  }

  // The row of reactions is a dialog called "Reactions", its buttons "Love", "Care" and so
  // on, "Remove Like" standing for the current one (from a capture).
  function inPicker(button) {
    var holder = button.closest('[role="dialog"], [role="toolbar"], [role="menu"]');
    return !!holder && (holder.getAttribute('role') !== 'dialog' ||
      /^(reactions|αντιδράσεις)$/i.test(holder.getAttribute('aria-label') || ''));
  }

  // The button that says and toggles the user's reaction.
  function reactButton(key) {
    var root = key ? articleOf(key) : scope();
    if (!root) return null;
    var buttons = all(root, '[role="button"]').filter(function (button) {
      if (!shown(button) || inPicker(button) || reactionShown(labelOf(button)) === null) return false;
      // In a comment, its own article only: replies nest inside.
      return key ? button.closest('[role="article"]') === root : !isInComment(button);
    });
    return key ? (buttons[0] || null) : ofWantedPost(buttons);
  }

  function hover(element) {
    var box = element.getBoundingClientRect();
    var at = { bubbles: true, cancelable: true, view: window, pointerType: 'mouse',
      clientX: box.left + box.width / 2, clientY: box.top + box.height / 2 };
    ['pointerover', 'pointerenter', 'mouseover', 'mouseenter', 'pointermove', 'mousemove'].forEach(function (type) {
      var Kind = type.indexOf('pointer') === 0 && window.PointerEvent ? window.PointerEvent : MouseEvent;
      element.dispatchEvent(new Kind(type, at));
    });
  }

  // Steps and requests of the last actions with their times, for the diagnostics.
  var trace = [];

  function note(what) {
    trace.push((Date.now() % 1000000) + ' ' + what);
    if (trace.length > 60) trace.shift();
  }

  // The events of one real press: some of Facebook's controls act on the earlier ones.
  function press(element) {
    note('press "' + labelOf(element).slice(0, 40) + '"');
    var box = element.getBoundingClientRect();
    [['pointerdown', 1], ['mousedown', 1], ['pointerup', 0], ['mouseup', 0]].forEach(function (step) {
      var Kind = step[0].indexOf('pointer') === 0 && window.PointerEvent ? window.PointerEvent : MouseEvent;
      element.dispatchEvent(new Kind(step[0], { bubbles: true, cancelable: true, view: window, pointerType: 'mouse',
        isPrimary: true, button: 0, buttons: step[1],
        clientX: box.left + box.width / 2, clientY: box.top + box.height / 2 }));
    });
    element.click();
  }

  // Tries until it gives something, for as long as a slow page may take.
  function waitFor(find, timeoutMs, then, otherwise, meanwhile) {
    var waited = 0;
    (function look() {
      var found = null;
      safely(function () { found = find(); });
      if (found) { safely(function () { then(found); }); return; }
      waited += 250;
      if (waited > timeoutMs) { otherwise(); return; }
      if (meanwhile && waited % 2000 === 0) safely(meanwhile);
      setTimeout(look, 250);
    })();
  }

  // Presses something and waits for Facebook to answer the request that follows. Failing
  // that, [shows] may tell from the page itself, which takes back what was refused.
  function confirm(kind, act, timeoutMs, shows, after) {
    var before = { ok: answers[kind].ok, failed: answers[kind].failed };
    act();
    waitFor(function () {
      if (answers[kind].failed > before.failed) return 'failed:refused';
      return answers[kind].ok > before.ok ? 'done' : null;
    }, timeoutMs, function (result) {
      action = result;
      if (result === 'done' && after) after();
    }, function () {
      var seen = false;
      safely(function () { seen = !!shows && shows(); });
      note('no answer; page shows it: ' + seen);
      action = seen ? 'done' : 'unconfirmed';
    });
  }

  // Further comments are on their way only when asked for.
  function lookFurther() { window.__ffwFeed.moreComments(); }

  // A reply can have come with the data while the page still keeps it folded away.
  function lookFor(key) {
    return function () {
      if (threadOf(key) !== key) window.__ffwFeed.replies(threadOf(key));
      lookFurther();
    };
  }

  // "React", or "Change Like reaction" once there is one: opens the row and nothing else.
  var OPENER = /^(react|react to .+|change .+ reaction.*|αντίδραση|αλλαγή .+)$/i;

  function openerBeside(button) {
    var node = button.parentElement;
    for (var level = 0; node && level < 5; level++, node = node.parentElement) {
      var inside = all(node, '[role="button"]').filter(function (other) { return OPENER.test(labelOf(other)); });
      // More than one: this reaches into another post.
      if (inside.length) return inside.length === 1 ? inside[0] : null;
    }
    return null;
  }

  // How the page is built around a control, without any text: which elements listen to what.
  function anatomy(element) {
    function handlers(e) {
      var key = Object.keys(e).filter(function (k) { return k.indexOf('__reactProps') === 0; })[0];
      return key ? Object.keys(e[key] || {}).filter(function (k) { return /^on[A-Z]/.test(k); }).join(',') : '';
    }
    function line(e) {
      var style = getComputedStyle(e);
      return e.tagName + ' ' + (e.getAttribute('role') || '') + ' [' + handlers(e) + ']' +
        (style.pointerEvents === 'none' ? ' no-pointer' : '') + (style.opacity !== '1' ? ' opacity ' + style.opacity : '') +
        (e.getAttribute('tabindex') ? ' tab ' + e.getAttribute('tabindex') : '');
    }
    var up = [];
    for (var node = element.parentElement; node && node !== document.body && up.length < 8; node = node.parentElement) up.push(line(node));
    return 'itself ' + line(element) + ' | inside ' + all(element, '*').slice(0, 8).map(line).join(' ; ') + ' | around ' + up.join(' ; ');
  }

  // Asked of the app through state(): a touch on the screen at a share of its width and height.
  var tapAt = null;

  // Pressing an option of the row was seen to send nothing (from a capture). While nothing
  // was sent and the row is still there, trying another way can't react twice.
  function choose(option, holds) {
    safely(function () { note('option: ' + anatomy(option)); });
    var ways = [
      // The one seen to work; a press alone was seen to do nothing.
      ['hover, then press', function () { hover(option); setTimeout(function () { if (!sentSince()) press(option); }, 300); }],
      ['plain press', function () { press(option); }],
      ['press inside', function () {
        var box = option.getBoundingClientRect();
        var hit = document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2);
        var inner = hit && option.contains(hit) ? hit : all(option, '*').pop();
        if (inner) { hover(inner); press(inner); }
      }],
      ['keyboard', function () {
        option.focus();
        ['keydown', 'keyup'].forEach(function (type) {
          option.dispatchEvent(new KeyboardEvent(type, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true }));
        });
      }],
      ['touch', function () {
        var box = option.getBoundingClientRect();
        var x = box.left + box.width / 2;
        var y = box.top + box.height / 2;
        var hit = document.elementFromPoint(x, y);
        // Only where nothing else would be touched instead.
        if (!hit || !option.contains(hit)) { note('covered or off screen'); return; }
        tapAt = 'tap:' + (x / window.innerWidth).toFixed(4) + ':' + (y / window.innerHeight).toFixed(4);
      }],
    ];
    var before = sent;
    function sentSince() { return sent > before; }
    confirm('react', function () {
      var next = 0;
      var waited = 0;
      setTimeout(function attempt() {
        // While it appears the row takes no pointer at all (from a capture).
        if (!next && waited < 2000 && getComputedStyle(option).pointerEvents === 'none') {
          waited += 100;
          setTimeout(attempt, 100);
          return;
        }
        if (action !== 'working' || sentSince() || !shown(option) || next >= ways.length) return;
        var way = ways[next++];
        note('trying: ' + way[0]);
        safely(way[1]);
        setTimeout(attempt, 1800);
      }, 200);
    }, 22000, holds);
  }

  function closePicker() {
    var open = all(document, '[role="dialog"]').filter(function (dialog) {
      return shown(dialog) && /^(reactions|αντιδράσεις)$/i.test(dialog.getAttribute('aria-label') || '');
    });
    if (!open.length) return false;
    var close = all(document, '[role="button"]').filter(function (button) {
      return shown(button) && /^close reactions$/i.test(labelOf(button));
    })[0];
    if (close) press(close);
    else document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true }));
    return true;
  }

  function react(key, wanted) {
    var closing = false;
    safely(function () { closing = closePicker(); });
    if (closing) setTimeout(function () { safely(function () { reactNow(key, wanted); }); }, 700);
    else reactNow(key, wanted);
  }

  function reactNow(key, wanted) {
    note('react ' + (key || 'post') + ' ' + wanted);
    var holds = function () {
      var now = reactButton(key);
      return !!now && reactionShown(labelOf(now)) === wanted;
    };
    waitFor(function () { return reactButton(key); }, key ? 20000 : 12000, function (button) {
      var current = reactionShown(labelOf(button));
      note('found "' + labelOf(button).slice(0, 50) + '"');
      // The row opens beside the button, so out of sight when that is.
      if (!onScreen(button) && !/^\/reel\//.test(location.pathname)) button.scrollIntoView({ block: 'center' });
      if (wanted < 0) {
        if (current < 0) { action = 'done'; return; }
        confirm('react', function () { press(button); }, 15000, holds);
        return;
      }
      if (wanted === current) { action = 'done'; return; }
      if (wanted === 0 && current < 0) {
        confirm('react', function () { press(button); }, 15000, holds);
        return;
      }
      // Only a row that appears now counts, not one left open elsewhere on the page.
      var before = new Set(all(document, '[role="button"]'));
      var opener = openerBeside(button);
      var tries = 0;
      if (opener) press(opener); else hover(button);
      waitFor(function () {
        // Resting the pointer on the button opens it as well.
        if (++tries === 12) hover(button);
        return all(document, '[role="button"]').filter(function (option) {
          return !before.has(option) && shown(option) && inPicker(option) &&
            !REMOVES.test(labelOf(option)) && reactionOf(labelOf(option)) === wanted;
        })[0];
      }, 8000, function (option) {
        choose(option, holds);
      }, function () {
        probed = all(document, '[role="button"], [role="menuitem"]')
          .filter(function (e) { return !before.has(e); }).map(labelOf).slice(0, 20);
        action = 'failed:picker';
      });
    }, function () { action = 'failed:button'; }, key ? lookFor(key) : null);
  }

  function boxes() {
    return all(document, '[role="textbox"][contenteditable="true"]').filter(shown);
  }

  function boxLabel(box) {
    return (box.getAttribute('aria-label') || '') + ' ' + (box.getAttribute('aria-placeholder') || '');
  }

  function squeezed(text) { return String(text).replace(/\s+/g, ''); }

  // A comment just sent isn't in what the page downloads, or not in a form known here. It is
  // on the page though: an article with the menu of one's own, a link that carries its
  // number, and its text.
  function announce(text, parent, names) {
    waitFor(function () {
      return all(document, '[role="article"]').map(function (article) {
        var anchors = all(article, 'a[href*="comment_id="]').filter(function (a) { return a.closest('[role="article"]') === article; });
        var key = anchors.length && linkedComment(anchors[0]);
        if (!key || sentComments[key] || !ownMenu(key)) return null;
        return squeezed(article.textContent).indexOf(squeezed(text)) >= 0 ? { key: key, article: article } : null;
      }).filter(Boolean)[0];
    }, 6000, function (found) {
      var image = found.article.querySelector('image');
      var named = /^(?:comment|reply) by (.+?)(?: to .+)? (?:a few|about|just|an?|\d+)\b/i.exec(found.article.getAttribute('aria-label') || '');
      note('shows the new one ' + found.key);
      var links = [];
      (names || []).forEach(function (name) {
        var anchor = all(found.article, 'a[href]').filter(function (a) { return a.textContent.trim() === name; }).pop();
        var at = text.indexOf(name);
        note('tag "' + name + '" is a link: ' + !!anchor);
        if (anchor) links.push({ start: at, end: at + name.length, url: anchor.href.split('?__')[0].split('&__')[0], kind: 'User' });
      });
      sentComments[found.key] = {
        id: found.key, mine: true, post: String(WANTED.id), parent: parent || null,
        author: (viewer && viewer.name) || (named && named[1]) || null, authorUrl: null,
        authorPicture: (viewer && viewer.picture) || (image && (image.getAttribute('xlink:href') || image.getAttribute('href'))) || null,
        text: text, textLinks: links, media: [], link: null, time: Math.floor(Date.now() / 1000), myReaction: null, replies: null,
      };
      pendingComments.push(found.key);
      flushComments();
    }, function () { note('the new one is not to be seen'); });
  }

  // Adds to the end of what the box holds.
  function insert(box, text, then, otherwise) {
    var before = squeezed(box.textContent);
    var wanted = squeezed(text);
    var has = function () {
      var now = squeezed(box.textContent);
      return now.length >= before.length + wanted.length && now.indexOf(wanted) >= 0;
    };
    box.focus();
    var selection = window.getSelection();
    selection.selectAllChildren(box);
    selection.collapseToEnd();
    var data = new DataTransfer();
    data.setData('text/plain', text);
    box.dispatchEvent(new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: data }));
    setTimeout(function () {
      if (!has()) safely(function () { box.focus(); document.execCommand('insertText', false, text); });
      setTimeout(function () { if (has()) then(); else otherwise(); }, 500);
    }, 500);
  }

  function empty(box) {
    box.focus();
    window.getSelection().selectAllChildren(box);
    // The page's editor hears of a changed selection a moment later.
    setTimeout(function () { safely(function () { document.execCommand('delete'); }); }, 150);
  }

  // What a box offers after "@" and some letters (from a capture): options in a list called
  // "Mentions suggestions", each a name with something about it below.
  function options() {
    return all(document, '[role="listbox"] [role="option"]').filter(function (option) {
      var list = option.closest('[aria-label^="Mentions"]');
      return list && shown(option);
    }).map(function (option) {
      var blocks = [];
      var walker = document.createTreeWalker(option, NodeFilter.SHOW_TEXT);
      while (walker.nextNode()) {
        var node = walker.currentNode;
        if (!node.data.trim() || node.parentElement.closest('svg')) continue;
        // A name can be in pieces, with the letters typed in bold.
        var block = node.parentElement;
        while (block !== option && /^inline$/.test(getComputedStyle(block).display)) block = block.parentElement;
        var last = blocks[blocks.length - 1];
        if (last && last.block === block) last.text += node.data; else blocks.push({ block: block, text: node.data });
      }
      var image = option.querySelector('image');
      return {
        element: option,
        name: blocks.length ? blocks[0].text.trim() : '',
        detail: blocks.slice(1).map(function (b) { return b.text.trim(); }).join(' ').replace(/^·\s*/, ''),
        picture: image && (image.getAttribute('xlink:href') || image.getAttribute('href')),
      };
    }).filter(function (option) { return option.name; });
  }

  function ats(box) { return (box.textContent.match(/@/g) || []).length; }

  // A picture has the same file name in every size it is served in.
  function pictureFile(url) { return ((/\/([^\/?#]+)(?:[?#]|$)/.exec(String(url || '').replace(/^https?:\/\/[^\/]+/, '')) || [])[1]) || null; }

  // The option meant by a name. For someone in the discussion only the picture tells them from
  // others of the same name; when it doesn't, nobody is picked rather than a stranger.
  function offered(part) {
    var named = options().filter(function (o) { return o.name === part.mention && (!part.detail || o.detail === part.detail); });
    var file = part.near && pictureFile(part.picture);
    if (!part.near) return named[0];
    var same = named.filter(function (o) { return file && pictureFile(o.picture) === file; });
    if (same.length === 1) return same[0];
    return named.length === 1 && (!file || !pictureFile(named[0].picture)) ? named[0] : null;
  }

  // Writes "@" and the letters the name was found with, and picks it from the list. It has
  // been picked once the "@" is gone, the name is there and the list has closed.
  function mention(box, part, then, otherwise) {
    var before = ats(box);
    insert(box, '@' + part.query, function () {
      waitFor(function () { return offered(part); }, 8000, function (option) {
        var picked = function () {
          return ats(box) <= before && !options().length && squeezed(box.textContent).indexOf(squeezed(part.mention)) >= 0;
        };
        var ways = [
          function () { press(option.element.querySelector('[tabindex]') || option.element); },
          function () { hover(option.element); press(option.element); },
          // Tab picks the marked one. Never Enter: with the list gone it would send.
          function () {
            for (var i = 0; i < 12 && option.element.getAttribute('aria-selected') !== 'true'; i++) key(box, 'ArrowDown', 40);
            if (option.element.getAttribute('aria-selected') === 'true') key(box, 'Tab', 9);
          },
        ];
        (function attempt(next) {
          if (picked()) { note('mentioned'); then(); return; }
          if (next >= ways.length || !option.element.isConnected) { note('not mentioned: "' + box.textContent.slice(-40) + '"'); otherwise(); return; }
          note('mention, way ' + next + ': ' + anatomy(option.element).slice(0, 200));
          safely(ways[next]);
          setTimeout(function () { attempt(next + 1); }, 1200);
        })(0);
      }, function () {
        note('wanted ' + pictureFile(part.picture) + ', offered: ' + options().map(function (o) { return o.name + '/' + o.detail + '/' + pictureFile(o.picture); }).join(' | '));
        otherwise();
      });
    }, otherwise);
  }

  function key(element, name, code) {
    ['keydown', 'keyup'].forEach(function (type) {
      element.dispatchEvent(new KeyboardEvent(type, { key: name, code: name, keyCode: code, which: code, bubbles: true, cancelable: true }));
    });
  }

  // The one thing like that in the form around a box.
  function beside(box, selector, test) {
    for (var node = box.parentElement, level = 0; node && level < 14; node = node.parentElement, level++) {
      if (all(node, '[role="textbox"]').length > 1) return null;
      var found = all(node, selector).filter(test || function () { return true; });
      if (found.length) return found.length === 1 ? found[0] : null;
    }
    return null;
  }

  function photoInput(box) {
    return beside(box, 'input[type="file"]', function (input) { return /image/.test(input.accept); });
  }

  function gifButton(box) {
    return beside(box, '[role="button"]', function (button) { return shown(button) && /^comment with a gif$/i.test(labelOf(button)); });
  }

  // A picture handed over by the app, in pieces of base64.
  var photoParts = [];
  var attaching = false;

  // Gives the form the file as if chosen, and waits until it has been sent up.
  function attach(box, then, otherwise) {
    var input = photoInput(box);
    if (!input) { otherwise('nophoto'); return; }
    var raw = atob(photoParts.join(''));
    photoParts = [];
    var bytes = new Uint8Array(raw.length);
    for (var i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
    var data = new DataTransfer();
    data.items.add(new File([bytes], 'photo.jpg', { type: 'image/jpeg' }));
    var before = { started: uploads.started, finished: uploads.finished, failed: uploads.failed };
    attaching = true;
    note('attach ' + bytes.length);
    input.files = data.files;
    input.dispatchEvent(new Event('change', { bubbles: true }));
    var stop = function () { attaching = false; otherwise('photo'); };
    waitFor(function () {
      if (uploads.failed > before.failed) return 'failed';
      return uploads.started > before.started && uploads.finished - before.finished >= uploads.started - before.started ? 'done' : null;
    }, 60000, function (result) {
      if (result === 'failed') { stop(); return; }
      attaching = false;
      // The form takes in what came back.
      setTimeout(function () { safely(then); }, 1500);
    }, stop);
  }

  // A tag that text got into is only text to Facebook, and the editor joins the two in one
  // piece. The user's old comments came out like that, without the space after the name too.
  function stillTags(box, names, plain) {
    var nodes = pieces(box);
    return names.every(function (name) {
      var alone = nodes.filter(function (n) { return squeezed(n.data) === squeezed(name); }).length;
      var joined = nodes.some(function (n) { return n.data.indexOf(name) >= 0 && squeezed(n.data) !== squeezed(name); });
      if (joined && alone < names.filter(function (other) { return other === name; }).length) return false;
      var spaced = function (text) { return new RegExp(name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&').replace(/\s+/g, '\\s+') + '\\s').test(text); };
      return !new RegExp('^\\s*' + name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + ' ').test(plain) || spaced(box.textContent);
    });
  }

  function pieces(box) {
    var found = [];
    var walker = document.createTreeWalker(box, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) found.push(walker.currentNode);
    return found;
  }

  // [parts]: pieces of text and mentions, in order.
  function type(box, parts, parent, withPhoto) {
    var plain = parts.map(function (part) { return part.mention || part.text; }).join('');
    var giveUp = function (why) {
      safely(function () { empty(box); });
      action = 'failed:' + why;
    };
    var names = parts.filter(function (part) { return part.mention; }).map(function (part) { return part.mention; });
    var finish = function () {
      if (!stillTags(box, names, plain)) {
        note('no longer tags: "' + names.join(', ') + '" in "' + box.textContent.slice(0, 80) + '" ' + anatomy(box).slice(0, 300));
        giveUp('tag');
        return;
      }
      confirm('comment', function () { send(box); }, 15000, null, withPhoto ? null : function () { announce(plain, parent, names); });
    };
    var next = function (index) {
      var part = parts[index];
      if (!part) {
        if (withPhoto) attach(box, finish, giveUp); else finish();
        return;
      }
      var go = function () { next(index + 1); };
      if (part.mention) { mention(box, part, go, function () { giveUp('mention'); }); return; }
      // A picked name may bring its own space.
      var text = /\s$/.test(box.textContent) ? part.text.replace(/^ /, '') : part.text;
      if (!text) go(); else insert(box, text, go, function () { giveUp('typing'); });
    };
    // Facebook opens the box for some answers with the name of who is answered already in it,
    // as a tag. Kept when it is wanted; otherwise only what the user sees is to be sent.
    var there = squeezed(box.textContent);
    if (there) note('the box had "' + box.textContent.slice(0, 60) + '" ' + anatomy(box).slice(0, 300));
    if (!there) { next(0); return; }
    if (parts[0] && parts[0].mention && there === squeezed(parts[0].mention)) { next(1); return; }
    empty(box);
    setTimeout(function () {
      safely(function () {
        if (squeezed(box.textContent)) { note('it would not go'); giveUp('typing'); } else next(0);
      });
    }, 700);
  }

  // ---- GIFs: Facebook's own picker, a dialog "Choose a GIF" with a field to search in and
  // buttons "Send GIF: …" (from a capture). Pressing one sends it at once.
  function gifDialog() {
    return all(document, '[role="dialog"]').filter(function (d) { return shown(d) && /^choose a gif$/i.test(d.getAttribute('aria-label') || ''); })[0];
  }

  function gifsShown() {
    var dialog = gifDialog();
    return !dialog ? [] : all(dialog, '[role="button"]').filter(function (b) { return /^send gif/i.test(b.getAttribute('aria-label') || ''); })
      .map(function (button) {
        var image = button.querySelector('img');
        return { element: button, label: button.getAttribute('aria-label').replace(/^send gif:\s*/i, ''), src: image ? image.src : '' };
      });
  }

  function openGifs(box, query, then, otherwise) {
    var search = function (dialog) {
      var field = dialog.querySelector('input');
      if (field && field.value !== query) {
        // The page only hears of a value set past its own bookkeeping.
        Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(field, query);
        field.dispatchEvent(new Event('input', { bubbles: true }));
      }
      then();
    };
    var open = gifDialog();
    if (open) { search(open); return; }
    var button = gifButton(box);
    if (!button) { otherwise(); return; }
    press(button);
    waitFor(function () { return gifDialog() && gifsShown().length ? gifDialog() : null; }, 10000, search, otherwise);
  }

  function closeGifs() {
    var dialog = gifDialog();
    if (dialog) key(dialog.querySelector('input') || dialog, 'Escape', 27);
  }

  function sendGif(target, query, src, label) {
    // The open one may belong to another box.
    closeGifs();
    setTimeout(function () {
      safely(function () {
        withBox(target, function (box) {
          // Left from looking names up; it could go out with the picture.
          if (!target && suggesting) { suggesting = false; empty(box); }
          openGifs(box, query, function () {
            waitFor(function () {
              return gifsShown().filter(function (g) { return src ? g.src === src : g.label === label; })[0];
            }, 10000, function (gif) {
              confirm('comment', function () { press(gif.element); }, 20000);
            }, function () { note('gifs: ' + gifsShown().length); closeGifs(); action = 'failed:gif'; });
          }, function () { action = 'failed:nogif'; });
        });
      });
    }, 800);
  }

  function send(box) {
    for (var node = box.parentElement, level = 0; node && level < 12; node = node.parentElement, level++) {
      // From here on it takes in another box, whose button this could be.
      if (all(node, '[role="textbox"]').length > 1) break;
      var found = all(node, '[role="button"]').filter(function (candidate) {
        return SEND_BUTTON.test(labelOf(candidate)) && shown(candidate) && !inPicker(candidate) &&
          candidate.getAttribute('aria-disabled') !== 'true';
      });
      if (found.length === 1) { press(found[0]); return; }
      if (found.length) break;
    }
    note('enter');
    var enter = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true };
    box.dispatchEvent(new KeyboardEvent('keydown', enter));
    box.dispatchEvent(new KeyboardEvent('keyup', enter));
  }

  // The box for a comment on the post itself.
  function postBox() {
    var root = scope();
    return ofWantedPost(boxes().filter(function (box) {
      return (root === document || root.contains(box)) && !isInComment(box) &&
        COMMENT_BOX.test(boxLabel(box)) && !REPLY_BOX.test(boxLabel(box));
    }));
  }

  function write(key, parts, withPhoto) {
    withBox(key, function (box) {
      var start = function () { type(box, parts, key ? threadOf(key) : null, withPhoto); };
      if (key || !suggesting) { start(); return; }
      // Left from looking names up.
      suggesting = false;
      empty(box);
      setTimeout(function () { safely(start); }, 700);
    });
  }

  // Hands over the box for a comment on the post, or for a reply to [key].
  function withBox(key, then) {
    if (!key) {
      var opened = false;
      waitFor(postBox, 12000, then, function () { action = 'failed:box'; },
        function () {
          if (opened) return;
          var button = ofWantedPost(all(scope(), '[role="button"]').filter(function (candidate) {
            return shown(candidate) && !isInComment(candidate) && OPENS_BOX.test(labelOf(candidate));
          }));
          if (button) { opened = true; button.click(); }
        });
      return;
    }
    waitFor(function () {
      var article = articleOf(key);
      return article && all(article, '[role="button"]').filter(function (button) {
        return button.closest('[role="article"]') === article && REPLY_BUTTON.test(labelOf(button));
      })[0];
    }, 12000, function (button) {
      var before = new Set(boxes());
      press(button);
      waitFor(function () {
        var now = boxes();
        var fresh = now.filter(function (box) { return !before.has(box); });
        if (fresh.length === 1) return fresh[0];
        // One that was already open for this thread takes the focus instead.
        // "Reply to Ann…" under "Comment by Ann 2 hours ago" (from a capture).
        var article = articleOf(key);
        var whose = article ? article.getAttribute('aria-label') || '' : '';
        var named = now.filter(function (box) {
          var name = /^(?:reply to|απάντηση (?:σε|προς))\s+(.+?)(?:…|\.\.\.)?\s*$/i.exec(box.getAttribute('aria-label') || '');
          return name && whose.indexOf(' ' + name[1] + ' ') >= 0;
        });
        if (named.length === 1) return named[0];
        var focused = now.filter(function (box) { return box === document.activeElement; })[0];
        return focused && REPLY_BOX.test(boxLabel(focused)) ? focused : null;
      }, 6000, then, function () { action = 'failed:box'; });
    }, function () { action = 'failed:button'; }, lookFor(key));
  }

  // The button "Edit, delete or report this" that only one's own comment has.
  function ownMenu(key) {
    var article = articleOf(key);
    return article && all(article, '[role="button"]').filter(function (button) {
      return button.closest('[role="article"]') === article && /^(edit, delete|επεξεργασία, διαγραφή)/i.test(button.getAttribute('aria-label') || '');
    })[0];
  }

  var EDIT_ENTRY = /^(edit|edit comment|επεξεργασία|επεξεργασία σχολίου)$/i;
  var DELETE_ENTRY = /^(delete|delete comment|διαγραφή|διαγραφή σχολίου)$/i;

  // The open menus, however marked: what holds their entries.
  function openMenus() {
    var menus = all(document, '[role="menu"]').filter(shown);
    if (menus.length) return menus;
    var holders = [];
    all(document, '[role="menuitem"]').filter(shown).forEach(function (item) {
      var holder = item.closest('[role="dialog"]') || item.parentElement;
      if (holders.indexOf(holder) < 0) holders.push(holder);
    });
    return holders;
  }

  // The one entry of the open menus called that. Not only by its role: a capture showed
  // "Report comment" as the only entry marked as one, under a button offering all three.
  function entry(name) {
    var found = [];
    openMenus().forEach(function (menu) {
      all(menu, '*').forEach(function (element) {
        if (!shown(element) || !name.test(labelOf(element))) return;
        if (Array.prototype.some.call(element.children, function (child) { return name.test(labelOf(child)); })) return;
        var target = element.closest('[role="menuitem"], [role="button"], a, [tabindex]');
        if (!target || !menu.contains(target)) target = element;
        if (found.indexOf(target) < 0) found.push(target);
      });
    });
    return found.length === 1 ? found[0] : null;
  }

  function noteMenus() {
    safely(function () {
      openMenus().forEach(function (menu) {
        note('menu: ' + all(menu, '*').filter(function (e) {
          return e.getAttribute('role') || e.getAttribute('aria-label') || (!e.children.length && buttonText(e));
        }).slice(0, 40).map(function (e) {
          return e.tagName + '/' + (e.getAttribute('role') || '') + (shown(e) ? '' : '/hidden') + ' "' + labelOf(e).slice(0, 40) + '"';
        }).join(' ; '));
      });
      if (!openMenus().length) note('no menu open');
    });
  }

  // Opens the menu of one's own comment and waits for an entry. A press on the button of a
  // menu that is open already closes it, so one left open is put away first.
  function fromOwnMenu(key, name, then, stop) {
    waitFor(function () { return ownMenu(key); }, 20000, function (button) {
      var left = openMenus().length > 0;
      if (closePicker() || left) dismiss();
      setTimeout(function () {
        safely(function () {
          var again = false;
          if (openMenus().length) { note('a menu stays open'); press(button); again = true; }
          press(button);
          var pressedAt = Date.now();
          waitFor(function () {
            if (!again && !openMenus().length && Date.now() - pressedAt > 3000) { again = true; press(button); }
            return entry(name);
          }, 15000, then, function () { noteMenus(); stop('menu'); });
        });
      }, left ? 700 : 300);
    }, function () { action = 'failed:button'; }, lookFor(key));
  }

  function dismiss() {
    (document.activeElement || document.body).dispatchEvent(new KeyboardEvent('keydown',
      { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true }));
  }

  // Deleting one's own comment: its own menu's "Delete", then "Delete" in the one dialog
  // that opens to ask. Those two names are not from a capture; anything else stops it.
  function remove(key) {
    note('remove ' + key);
    var stop = function (why) {
      note('dialogs: ' + all(document, '[role="dialog"] [role="button"], [role="alertdialog"] [role="button"]')
        .filter(function (b) { return shown(b) && !inPicker(b) && !isInComment(b); }).map(labelOf).slice(0, 20).join(' | '));
      safely(dismiss);
      action = 'failed:' + why;
    };
    var before = null;
    fromOwnMenu(key, DELETE_ENTRY, function (item) {
      before = new Set(all(document, '[role="dialog"], [role="alertdialog"]'));
      noteMenus();
      press(item);
      waitFor(function () {
        var sure = [];
        all(document, '[role="dialog"], [role="alertdialog"]').forEach(function (dialog) {
          if (before.has(dialog) || !shown(dialog)) return;
          all(dialog, '[role="button"]').forEach(function (button) {
            if (shown(button) && DELETE_ENTRY.test(labelOf(button)) && sure.indexOf(button) < 0) sure.push(button);
          });
        });
        return sure.length === 1 ? sure[0] : null;
      }, 8000, function (button) {
        confirm('remove', function () { press(button); }, 15000, function () { return !articleOf(key); });
      }, function () { stop('dialog'); });
    }, stop);
  }

  // Changing one's own comment. The names of the menu's entry and of the box are not from a
  // capture, so each step checks what it has got: the box must hold the comment's present
  // text, and exactly the new one before it is saved. Only "Edit" is chosen here.
  // [tags]: the names in the new text that are tags in the old one, in order.
  function edit(key, was, text, tags) {
    note('edit ' + key);
    var box = null;
    var giveUp = function (why) {
      safely(function () {
        var escape = { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true };
        (box || document.activeElement || document.body).dispatchEvent(new KeyboardEvent('keydown', escape));
      });
      action = 'failed:' + why;
    };
    var boxesBefore = null;
    fromOwnMenu(key, EDIT_ENTRY, function (item) {
      boxesBefore = new Set(boxes());
      noteMenus();
      press(item);
      waitFor(function () {
        return boxes().filter(function (candidate) {
          return !boxesBefore.has(candidate) && squeezed(candidate.textContent) === squeezed(was);
        })[0];
      }, 8000, function (found) {
        box = found;
        (tags && tags.length ? retypeAround : retype)(box, text, giveUp, function () {
          confirm('edit', function () {
            box.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true }));
          }, 15000, function () {
            var now = articleOf(key);
            return !shown(box) && !!now && squeezed(now.textContent).indexOf(squeezed(text)) >= 0;
          });
        }, was, tags);
      }, function () {
        note('boxes: ' + boxes().map(boxLabel).join(' | '));
        giveUp('box');
      });
    }, giveUp);
  }

  // Where in [nodes] the character [offset] of their [text] is. Line breaks are not in them.
  function placeOf(nodes, text, offset) {
    var node = 0;
    var inside = 0;
    for (var i = 0; i < offset; i++) {
      while (nodes[node] && inside >= nodes[node].data.length) { node++; inside = 0; }
      if (text[i] === '\n' && (!nodes[node] || nodes[node].data[inside] !== '\n')) continue;
      if (!nodes[node] || squeezed(nodes[node].data[inside]) !== squeezed(text[i])) return null;
      inside++;
    }
    return nodes[node] ? { node: nodes[node], offset: inside } : null;
  }

  // Changes only what is around the tags: typed anew, they would be plain text.
  function retypeAround(box, text, giveUp, then, was, tags) {
    // What is before, between and after them.
    var around = function (whole) {
      var from = 0;
      var parts = [];
      for (var i = 0; i < tags.length; i++) {
        var at = whole.indexOf(tags[i], from);
        if (at < 0) return null;
        parts.push(whole.slice(from, at));
        from = at + tags[i].length;
      }
      return parts.concat(whole.slice(from));
    };
    var before = around(was);
    var after = around(text);
    if (!before || !after) { giveUp('tag'); return; }
    // From the end, so that what is still to change stays where it was.
    (function change(index) {
      if (index < 0) {
        if (squeezed(box.textContent) !== squeezed(text)) { giveUp('typing'); return; }
        if (!stillTags(box, tags, text)) { note('no longer tags: ' + anatomy(box).slice(0, 300)); giveUp('tag'); return; }
        then();
        return;
      }
      if (before[index] === after[index]) { change(index - 1); return; }
      var nodes = pieces(box);
      var places = [];
      var from = 0;
      tags.forEach(function (name) {
        for (var i = from; i < nodes.length && squeezed(nodes[i].data) !== squeezed(name); i++);
        places.push(i);
        from = i + 1;
      });
      if (places[places.length - 1] >= nodes.length) { note('tags not found: ' + anatomy(box).slice(0, 300)); giveUp('tag'); return; }
      var first = index ? places[index - 1] + 1 : 0;
      var last = (index < tags.length ? places[index] : nodes.length) - 1;
      var range = document.createRange();
      if (first <= last) {
        range.setStart(nodes[first], 0);
        range.setEnd(nodes[last], nodes[last].data.length);
      } else if (index) {
        range.setStart(nodes[first - 1], nodes[first - 1].data.length);
      } else {
        range.setStart(nodes[0], 0);
      }
      // Only what differs: a space left beside a tag keeps what is written out of it.
      var old = before[index];
      var fresh = after[index];
      var head = 0;
      while (head < old.length && head < fresh.length && old[head] === fresh[head]) head++;
      var tail = 0;
      while (tail < old.length - head && tail < fresh.length - head && old[old.length - 1 - tail] === fresh[fresh.length - 1 - tail]) tail++;
      var start = first <= last && placeOf(nodes.slice(first, last + 1), old, head);
      var end = first <= last && placeOf(nodes.slice(first, last + 1), old, old.length - tail);
      if (start && end) {
        range.setStart(start.node, start.offset);
        range.setEnd(end.node, end.offset);
        fresh = fresh.slice(head, fresh.length - tail);
      }
      var pick = function () {
        box.focus();
        var selection = window.getSelection();
        selection.removeAllRanges();
        selection.addRange(range);
      };
      var others = squeezed(before.slice(0, index).join('')).length + squeezed(after.slice(index + 1).join('')).length + squeezed(tags.join('')).length;
      var right = function () { return squeezed(box.textContent).length === others + squeezed(after[index]).length; };
      var held = box.textContent;
      pick();
      // The page's editor hears of a changed selection a moment later.
      setTimeout(function () {
        safely(function () {
          if (!fresh) { document.execCommand('delete'); return; }
          var data = new DataTransfer();
          data.setData('text/plain', fresh);
          box.dispatchEvent(new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: data }));
        });
        setTimeout(function () {
          safely(function () {
            if (box.textContent === held && fresh) { pick(); document.execCommand('insertText', false, fresh); }
          });
          setTimeout(function () {
            safely(function () { if (right()) change(index - 1); else giveUp('typing'); });
          }, 500);
        }, 500);
      }, 150);
    })(tags.length);
  }

  function retype(box, text, giveUp, then) {
    var fill = function (way) {
      box.focus();
      window.getSelection().selectAllChildren(box);
      // The page's editor hears of a changed selection a moment later.
      setTimeout(function () { safely(way); }, 150);
    };
    var right = function () { return squeezed(box.textContent) === squeezed(text); };
    fill(function () {
      var data = new DataTransfer();
      data.setData('text/plain', text);
      box.dispatchEvent(new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: data }));
    });
    setTimeout(function () {
      if (!right()) fill(function () { document.execCommand('insertText', false, text); });
      setTimeout(function () { if (right()) then(); else giveUp('typing'); }, 800);
    }, 800);
  }

  // Whether the post's box holds what was typed to look a name up.
  var suggesting = false;
  var suggestTurn = 0;

  var probed = [];
  var reelOpened = false;

  // What the buttons of the post's page are called, where they sit and what they are near.
  function pageShape() {
    var sampled = [];
    var interesting = all(document, '[role="button"], [role="textbox"], [role="dialog"], [role="article"]');
    var lines = interesting.filter(function (e) {
      return e.getAttribute('aria-label') || reactionOf(buttonText(e)) === 0 || e.getAttribute('role') !== 'button';
    }).filter(function (e) {
      var article = e.closest('[role="article"]');
      return !article || !isInComment(article.firstElementChild || article) || sampled.indexOf(article) >= 0 ||
        (sampled.length < 4 && sampled.push(article));
    }).slice(0, 160).map(function (e) {
      var within = e.parentElement && e.parentElement.closest('[role="article"], [role="dialog"], form');
      var box = e.getBoundingClientRect();
      return e.getAttribute('role') + ' "' + String(e.getAttribute('aria-label') || buttonText(e)).slice(0, 50) + '"' +
        ' in ' + (within ? (within.getAttribute('role') || 'form') + ' "' +
          String(within.getAttribute('aria-label') || '').slice(0, 30) + '"' : 'page') +
        (box.width ? ' at ' + Math.round(box.left) + ',' + Math.round(box.top) : ' hidden');
    });
    var links = all(document, 'a[href]').map(function (a) { return a.pathname + (a.search.match(/[?&](story_fbid|fbid|v|comment_id)=[^&]+/) || [''])[0]; })
      .filter(function (p) { return /(posts|permalink|videos|reel|photo|comment_id|story_fbid)/.test(p); });
    return '\n' + lines.join('\n') + '\nlinks: ' + links.slice(0, 40).join(' ') +
      '\nafter hovering like: ' + JSON.stringify(probed);
  }

  window.__ffwFeed = {
    // Rests the pointer on the first "Like" to see what appears. Presses nothing.
    probe: function () {
      var like = reactButton(null);
      if (!like) return 'no like';
      var before = new Set(all(document, '[role="button"]'));
      hover(like);
      setTimeout(function () {
        probed = all(document, '[role="button"]').filter(function (e) { return !before.has(e); }).map(labelOf).slice(0, 20);
      }, 1500);
      return 'probing';
    },
    olderNotifications: function () {
      var button = all(document, '[role="button"]').filter(function (b) {
        return shown(b) && /^(see previous notifications|προβολή προηγούμενων ειδοποιήσεων)$/i.test(labelOf(b));
      })[0];
      if (button) press(button);
      // Once pressed, further ones come with scrolling.
      else window.scrollTo(0, document.documentElement.scrollHeight);
    },
    // Starts an action; state() says how it went: working, done, unconfirmed or failed:why.
    react: function (key, wanted) {
      if (action === 'working') return 'busy';
      action = 'working';
      safely(function () { react(key, wanted); });
      return 'started';
    },
    write: function (key, parts, withPhoto) {
      if (action === 'working') return 'busy';
      action = 'working';
      safely(function () { write(key, typeof parts === 'string' ? [{ text: parts }] : parts, withPhoto); });
      return 'started';
    },
    // What the post's box takes besides text; empty while there is no box.
    offers: function () {
      var box = postBox();
      return box ? 'box' + (photoInput(box) ? ' photo' : '') + (gifButton(box) ? ' gif' : '') : '';
    },
    photoPart: function (part, first) {
      if (first) photoParts = [];
      photoParts.push(part);
      return 'ok';
    },
    // Looks names up in the post's own box, which is emptied before anything is written.
    suggest: function (query) {
      if (action === 'working') return 'busy';
      var box = postBox();
      if (!box) return 'no box';
      suggesting = true;
      var turn = ++suggestTurn;
      empty(box);
      setTimeout(function () {
        if (turn === suggestTurn && action !== 'working') insert(box, '@' + query, function () {}, function () {});
      }, 300);
      return 'ok';
    },
    suggestions: function () {
      return JSON.stringify(options().map(function (o) { return { name: o.name, detail: o.detail, picture: o.picture }; }));
    },
    endSuggesting: function () {
      suggestTurn++;
      var box = suggesting && action !== 'working' ? postBox() : null;
      if (box) { suggesting = false; empty(box); }
      return 'ok';
    },
    gifs: function (query) {
      if (action === 'working') return 'busy';
      var box = postBox();
      if (!box) return 'no box';
      openGifs(box, query, function () {}, function () {});
      return 'ok';
    },
    gifList: function () {
      return JSON.stringify(gifsShown().map(function (g) { return { label: g.label, src: g.src }; }));
    },
    moreGifs: function () {
      var last = gifsShown().pop();
      if (last) last.element.scrollIntoView({ block: 'end' });
      return 'ok';
    },
    closeGifs: function () { if (action !== 'working') closeGifs(); return 'ok'; },
    sendGif: function (key, query, src, label) {
      if (action === 'working') return 'busy';
      action = 'working';
      safely(function () { sendGif(key, query, src, label); });
      return 'started';
    },
    remove: function (key) {
      if (action === 'working') return 'busy';
      action = 'working';
      safely(function () { remove(key); });
      return 'started';
    },
    // The steps of what was done, oldest first.
    record: function () { return trace.join('\n'); },
    edit: function (key, was, text, tags) {
      if (action === 'working') return 'busy';
      action = 'working';
      safely(function () { edit(key, was, text, tags); });
      return 'started';
    },
    state: function () {
      var tap = tapAt;
      tapAt = null;
      return action === 'working' && tap ? tap : action;
    },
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
      if (/^\/reel\//.test(location.pathname)) {
        // Closed behind its "Comment, 44 comments" button. Scrolling the page instead would
        // go on to the next reel.
        var opener = reelOpened ? null : ofWantedPost(all(document, '[role="button"]').filter(function (button) {
          return shown(button) && OPENS_BOX.test(labelOf(button));
        }));
        if (opener) { reelOpened = true; opener.click(); return; }
        var articles = all(document, '[role="article"]').filter(shown);
        if (articles.length) articles[articles.length - 1].scrollIntoView({ block: 'nearest' });
      } else if (scope() !== document) {
        // Scrolling the page would load the feed behind the dialog instead.
        var own = all(scope(), '[role="article"]').filter(shown);
        if (own.length) own[own.length - 1].scrollIntoView({ block: 'end' });
      } else {
        window.scrollTo(0, document.documentElement.scrollHeight);
      }
      var buttons = buttonsIn(scope(), asksForComments);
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
            return target && threadOf(target.reply || target.comment) !== id && target.comment !== id;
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
        '\nbells: ' + JSON.stringify(bells()) + ' unread: ' + unread +
        (!WANTED_REEL ? '' : '\nreel: ' + JSON.stringify(reel).slice(0, 800)) +
        (!WANTED_PHOTO ? '' : '\nphoto: ' + JSON.stringify(photo).slice(0, 600)) +
        (!READS_NOTIFICATIONS ? '' : '\nshapes:\n' + Object.keys(notificationShapes).slice(0, 40).map(function (shape) {
          return notificationShapes[shape] + ' x ' + shape;
        }).join('\n') + '\nread: ' + Object.keys(notifications).map(function (id) {
          var one = notifications[id];
          var names = [];
          safely(function () { new URL(one.url, location.origin).searchParams.forEach(function (v, k) { names.push(k === 'notif_t' ? k + '=' + v : k); }); });
          return '\n' + one.from + ' ' + (one.unread ? 'unread ' : '') + one.time + ' ' + (one.picture ? 'pic ' : '') +
            String(one.url).split('?')[0] + ' ' + names.join(',') + ' "' + one.text.slice(0, 60) + '"';
        }).join('') + '\nlinks: ' + all(document, '[role="main"] a[href], [role="dialog"] a[href]').slice(0, 40).map(function (a) {
          return a.pathname + '?' + a.search.replace(/=[^&]*/g, '') + ' "' + buttonText(a).slice(0, 40) + '"';
        }).join('\n')) +
        (READS_POSTS ? '' : '\nwanted: ' + JSON.stringify(WANTED) + '\nstories: ' + JSON.stringify(seenStories) +
          '\ncomments by post: ' + Object.keys(seenComments).map(function (target) {
            return target + ' x' + Object.keys(seenComments[target]).length;
          }).join(', ') + '\npage: ' + pageShape()) +
        (READS_POSTS ? '' : '\nbuttons: ' + JSON.stringify(buttonsIn(document, function (text) {
          return text.length > 0 && text.length < 60;
        }).slice(0, 60).map(buttonText)) +
        '\nlabels: ' + JSON.stringify(all(document, '[role="button"][aria-label], [role="textbox"], [role="dialog"]')
          .slice(0, 80).map(function (e) {
            return e.getAttribute('role') + ':' + String(e.getAttribute('aria-label') || '').slice(0, 40);
          })) +
        '\nlast action: ' + action + ' answers: ' + JSON.stringify(answers) + ' uploads: ' + JSON.stringify(uploads) + '\nrequests: ' + mutations.join(' ') + '\ntrace:\n' + trace.join('\n')) +
        '\n\n' + samples.map(skeleton).join('\n\n=====\n\n');
    },
  };
})();
