# ponts JavaScript : noms gardés (appelés depuis la page)
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
-keepattributes JavascriptInterface
# tout le reste est renommé et raccourci
-repackageclasses ''
-allowaccessmodification
