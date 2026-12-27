// Feed probe, mobile half: how much of a post can be read from m.facebook.com's rendered
// markup. Same report shape as feed_probe_desktop.js. Posts are gathered on every scroll
// step because rows far from the viewport lose their content (see feed_filter.js).
(function () {
  if (window.__ffwProbe) return;

  var POST = '[data-tracking-duration-id]';
  var GROUP_SUFFIX = ' group profile picture';
  var posts = {};
  var order = [];

  function clean(text) { return (text || '').replace(/\s+/g, ' ').trim(); }

  function gather() {
    var nodes = document.querySelectorAll(POST);
    for (var i = 0; i < nodes.length; i++) {
      var post = nodes[i];
      if (post.parentElement && post.parentElement.closest(POST)) continue;
      var text = clean(post.innerText);
      if (!text) continue;
      var id = post.getAttribute('data-tracking-duration-id');
      if (posts[id] && posts[id].text.length >= text.length) continue;

      var link = post.querySelector('[role="link"]');
      var picture = post.querySelector('[aria-label$="' + GROUP_SUFFIX + '"]');
      var groupLabel = picture ? picture.getAttribute('aria-label') : '';
      var anchor = post.querySelector('a[href*="/posts/"],a[href*="/permalink/"],a[href*="story.php"]');
      var images = 0;
      var imgs = post.querySelectorAll('img');
      for (var j = 0; j < imgs.length; j++) if (imgs[j].getBoundingClientRect().width >= 150) images++;

      if (!posts[id]) order.push(id);
      posts[id] = {
        id: id,
        author: link ? clean(link.textContent) : null,
        group: picture ? clean(groupLabel.slice(0, -GROUP_SUFFIX.length)) : null,
        text: text,
        // Only the relative form ("5h") is ever rendered, so there is no real time.
        time: null,
        url: anchor ? anchor.getAttribute('href') : null,
        images: images,
        videos: post.querySelectorAll('video,[data-video-url]').length,
        truncated: /see more|περισσότερα/i.test(text),
      };
    }
  }

  window.__ffwProbe = {
    scroll: function () {
      gather();
      window.scrollBy(0, Math.round(window.innerHeight * 1.5));
    },
    report: function () {
      gather();
      return JSON.stringify({
        location: location.origin + location.pathname,
        title: document.title,
        stats: { containers: document.querySelectorAll(POST).length },
        categories: {},
        domArticles: 0,
        hasLoginForm: !!document.querySelector('input[name="pass"]'),
        posts: order.map(function (id) { return posts[id]; }),
        structure: '',
      });
    },
  };
})();
