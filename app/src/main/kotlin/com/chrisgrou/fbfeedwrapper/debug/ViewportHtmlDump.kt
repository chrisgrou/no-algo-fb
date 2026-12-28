package com.chrisgrou.fbfeedwrapper.debug

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Grabs the HTML of whatever is actually visible on screen right now — samples
 * elementFromPoint down the viewport, walks a few levels up each hit for context,
 * dedups — rather than the whole page. Lets us read the real feed markup and fix
 * feed_filter.js's selectors without a desktop DevTools connection.
 *
 * No hard truncation here: the result goes to a file (see [shareHtmlDump]), not the
 * clipboard, so there's no practical size limit to guard against — only a generous
 * safety cap against a pathological capture.
 */
const val DUMP_VIEWPORT_HTML_JS = """
(function () {
  var vw = window.innerWidth, vh = window.innerHeight;
  var seen = new Set();
  var blocks = [];
  for (var y = 40; y < vh; y += 100) {
    var el = document.elementFromPoint(Math.floor(vw / 2), y);
    if (!el) continue;
    var node = el;
    for (var i = 0; i < 4 && node.parentElement; i++) node = node.parentElement;
    if (seen.has(node)) continue;
    seen.add(node);
    blocks.push(node);
  }
  var html = blocks.map(function (b) { return b.outerHTML; }).join('\n\n<!-- ===== -->\n\n');
  var SAFETY_CAP = 2000000;
  return html.length > SAFETY_CAP ? html.substring(0, SAFETY_CAP) + '\n...[truncated]' : html;
})();
"""

/**
 * Per-post report of what the filter actually sees and does: the avatar's aria-label,
 * the author name derived from it, whether that name is in the allow-list, and the
 * rects of both the avatar and the row we picked. Four hiding mechanisms in a row have
 * reported success while posts stayed on screen, so this replaces guessing about the
 * cause with the ground truth of what the running filter reads for each post.
 *
 * Prepended to the HTML capture rather than shipped separately so one shared file
 * carries both the decisions and the markup they were made from.
 */
const val DUMP_FILTER_REPORT_JS = """
(function () {
  var AV = '[data-testid^="post-profile-image-"]';
  var POST = '[data-tracking-duration-id]';
  var LINK = '[role="link"]';
  var allowed = [];
  try { allowed = JSON.parse(window.NativeFilter.getAllowedAuthorsJson()); } catch (e) {}
  var lines = ['ALLOW-LIST: ' + JSON.stringify(allowed), ''];
  var posts = document.querySelectorAll(POST);
  lines.push('POST CONTAINERS FOUND: ' + posts.length);
  // Every direct child of the feed scroller with its on-screen height: a vertical gap
  // that survives hiding shows up here as a child with real height, little or no text
  // and none of the ffw marks, and says which one (index, tag, inline style) to look at.
  var scr = document.querySelector('[data-type="vscroller"]');
  if (scr) {
    lines.push('SCROLLER CHILDREN: ' + scr.children.length);
    for (var c = 0; c < scr.children.length; c++) {
      var ch = scr.children[c];
      var cr = ch.getBoundingClientRect();
      if (cr.height < 40) continue;
      lines.push('  child[' + c + '] top=' + Math.round(cr.top) + ' h=' + Math.round(cr.height) +
        ' textLen=' + (ch.innerText || '').trim().length +
        ' imgs=' + ch.querySelectorAll('img').length +
        ' posts=' + ch.querySelectorAll(POST).length +
        ' hidden=' + ch.getAttribute('data-ffw-hidden') + ' gap=' + ch.getAttribute('data-ffw-gap') +
        ' hasContent=' + ch.getAttribute('data-ffw-has-content') +
        ' style="' + (ch.getAttribute('style') || '').substring(0, 80) + '"');
    }
  }
  lines.push('');
  lines.push('AVATARS FOUND: ' + document.querySelectorAll(AV).length);
  lines.push('');
  // Iterates containers, not avatars: posts whose avatar lacks the testid (group
  // posts, some ads) are precisely the ones that used to be skipped entirely.
  for (var i = 0; i < posts.length; i++) {
    var post = posts[i];
    var nested = post.parentElement && post.parentElement.closest(POST) ? ' NESTED' : '';
    var link = post.querySelector(LINK);
    var source = link ? (link.textContent || '').replace(/\s+/g, ' ').trim() : '';
    var a = post.querySelector(AV);
    var label = a ? (a.getAttribute('aria-label') || '(none)') : '(no avatar w/ testid)';
    var pr = post.getBoundingClientRect();

    lines.push('[' + i + ']' + nested + ' trackingId=' + post.getAttribute('data-tracking-duration-id'));
    lines.push('    source (first role=link) = "' + source + '"  allowed=' + (allowed.indexOf(source) >= 0));
    lines.push('    avatar aria-label        = "' + label + '"');
    lines.push('    post rect: top=' + Math.round(pr.top) + ' w=' + Math.round(pr.width) + ' h=' + Math.round(pr.height) +
      ' hiddenAttr=' + post.getAttribute('data-ffw-hidden') + ' display=' + getComputedStyle(post).display);
    lines.push('    post text: "' + (post.innerText || '').replace(/\s+/g, ' ').substring(0, 160) + '"');
    lines.push('');
  }
  return lines.join('\n');
})();
"""

/**
 * Diagnostic for the top nav bar (still-unsolved: it sometimes doesn't reappear on
 * scroll-up after Facebook hides it) plus the two page-identity signals the rest of
 * the app now depends on (document.title, drives both feed_filter.js's isFeedPage()
 * and the floating Settings icon's visibility) — so a capture right when the bar is
 * missing shows both "is it really gone" and "does the app agree about what page
 * this is" in one file, instead of needing several separate captures.
 */
const val DUMP_NAV_REPORT_JS = """
(function () {
  var lines = ['===== NAV BAR DIAGNOSTIC ====='];
  lines.push('document.title = "' + document.title + '"');
  lines.push('location.href = "' + location.href + '"');
  lines.push('window.scrollY = ' + window.scrollY);
  lines.push('');

  // resume_guard.js's record of what fired around backgrounding/resuming, and whether
  // this page load was a reload. Together those separate "the WebView was thrown away
  // and reloaded" from "the DOM survived but Facebook re-rendered the feed anyway" —
  // the two need completely different fixes and look identical from the outside.
  lines.push('===== RESUME LOG =====');
  var rlog = window.__ffwResumeLog;
  if (!rlog) {
    lines.push('(resume_guard.js not installed)');
  } else if (!rlog.length) {
    lines.push('(empty)');
  } else {
    for (var r = 0; r < rlog.length; r++) lines.push('  ' + rlog[r]);
  }
  lines.push('');

  // feed_filter.js's record of when more posts were asked for and when they came.
  lines.push('===== LOADING LOG =====');
  var loads = window.__ffwLoadLog || [];
  for (var q = 0; q < loads.length; q++) lines.push('  ' + loads[q]);
  if (!loads.length) lines.push('(empty)');
  lines.push('');

  var tablists = document.querySelectorAll('[role="tablist"]');
  lines.push('[role="tablist"] COUNT: ' + tablists.length);
  for (var k = 0; k < tablists.length; k++) {
    var tl = tablists[k];
    var tlRect = tl.getBoundingClientRect();
    var tlStyle = getComputedStyle(tl);
    lines.push('  [' + k + '] rect: top=' + Math.round(tlRect.top) + ' w=' + Math.round(tlRect.width) +
      ' h=' + Math.round(tlRect.height) + ' display=' + tlStyle.display +
      ' visibility=' + tlStyle.visibility + ' opacity=' + tlStyle.opacity);
    lines.push('  inline style="' + (tl.getAttribute('style') || '') + '"');
    var p = tl.parentElement;
    var depth = 0;
    while (p && depth < 3) {
      var pr = p.getBoundingClientRect();
      var ps = getComputedStyle(p);
      lines.push('  ancestor[' + depth + '] tag=' + p.tagName + ' rect: h=' + Math.round(pr.height) +
        ' display=' + ps.display + ' style="' + (p.getAttribute('style') || '') + '"');
      p = p.parentElement;
      depth++;
    }
  }
  lines.push('');

  var tabs = document.querySelectorAll('[role="tab"]');
  lines.push('[role="tab"] COUNT: ' + tabs.length);
  for (var i = 0; i < tabs.length; i++) {
    var t = tabs[i];
    var tRect = t.getBoundingClientRect();
    lines.push('  [' + i + '] aria-label="' + (t.getAttribute('aria-label') || '') + '" tag=' + t.tagName +
      ' rect: top=' + Math.round(tRect.top) + ' w=' + Math.round(tRect.width) + ' h=' + Math.round(tRect.height));
  }
  return lines.join('\n');
})();
"""

/** Writes the debug capture to a cache file and opens the system share sheet for it, so
 *  it can be sent anywhere (email, messaging, "save to files") without the clipboard's
 *  size limits. */
fun shareHtmlDump(context: Context, report: String, html: String) =
    shareDebugText(
        context,
        "feed_dump",
        "===== APP START =====\n${processStart()}\n\n===== APP EXITS =====\n${lastExits(context)}\n\n===== FILTER REPORT =====\n\n$report\n\n===== VIEWPORT HTML =====\n\n$html",
    )

/** When this process began, on the clock of the page's own logs: how long the first post took. */
private fun processStart(): String {
    val at = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime())
    return SimpleDateFormat("HH:mm:ss.SSS 'UTC'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(at))
}

/** When and why the app was last closed, as Android tells it: a feed that starts over after
 *  a while away may simply be a new page, in a new process. */
private fun lastExits(context: Context): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "(before Android 11 there is no record)"
    val exits = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10)
    val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    return exits.joinToString("\n") {
        val why = when (it.reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
            ApplicationExitInfo.REASON_SIGNALED -> "killed, signal ${it.status}"
            ApplicationExitInfo.REASON_CRASH -> "crash"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
            ApplicationExitInfo.REASON_ANR -> "not responding"
            ApplicationExitInfo.REASON_USER_REQUESTED -> "asked by the user"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "too much battery or memory"
            ApplicationExitInfo.REASON_EXIT_SELF -> "closed itself"
            else -> "reason ${it.reason}"
        }
        "${time.format(Date(it.timestamp))} $why, importance ${it.importance}, ${it.pss / 1024} MB, ${it.description ?: ""}"
    }.ifEmpty { "(none)" }
}

fun shareDebugText(context: Context, name: String, text: String) {
    val dir = File(context.cacheDir, "debug").apply { mkdirs() }
    val file = File(dir, "${name}_${System.currentTimeMillis()}.txt")
    file.writeText(text)

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(Intent.createChooser(intent, "Αποστολή feed debug dump").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
