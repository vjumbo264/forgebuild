# Engine defaults. Compose needs no special rules with R8 full mode off defaults.
-dontwarn org.jetbrains.annotations.**
-keepclassmembers class * implements android.os.Parcelable { public static final android.os.Parcelable$Creator *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
