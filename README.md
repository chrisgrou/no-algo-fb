# SaneBook Next

Android app (Kotlin, Jetpack Compose) that shows a personal Facebook feed in its own UI:
newest first, only from the groups, pages and people on the user's allow-list.
**Personal-use, sideload-only**; not meant for the Play Store.

The previous app, a wrapper around m.facebook.com, lives on `claude/read-file-1ifwyn`.
The two install side by side and update from separate releases.

## How it works

- `feed/FeedController.kt` loads one of Facebook's desktop feed pages in a WebView that is
  covered by our own list. `assets/feed_reader.js` reads the posts out of the JSON that
  page downloads for itself.
- `feed/FeedScreen.kt` draws them. Three views: the allow-list (default), everything
  followed, and Facebook's own home feed. Two layouts: large pictures (default) and a list.
- `feed/Preview.kt` shows a held post or comment whole, over the screen it was held on.
- `feed/PostScreen.kt` shows a post with its comments, which `feed/CommentsController.kt`
  reads the same way from the post's own page. Videos play in `feed/VideoPlayer.kt`.
- `feed/SourceScreen.kt` shows the posts of one group, page or person.
- `web/PostWebScreen.kt` opens Facebook's own page, for liking and commenting.

When Facebook changes its data and posts stop loading, "Αποστολή διαγνωστικών" in the
settings shares the shape of what arrived, which is what `feed_reader.js` has to match.

## Build

`./gradlew assembleRelease`. Every push to `sanebook-next` replaces the `next-latest`
release, which the app's update check looks at.
