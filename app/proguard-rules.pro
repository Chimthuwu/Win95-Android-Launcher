# The Control PC screen's web page calls these by name.
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }

# Readable names in crash reports.
-keepattributes SourceFile,LineNumberTable
-dontobfuscate
