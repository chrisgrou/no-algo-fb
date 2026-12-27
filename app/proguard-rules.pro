# Called by name from feed_reader.js, which R8 can't see.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
# Keeps crash reports readable.
-keepattributes SourceFile,LineNumberTable
