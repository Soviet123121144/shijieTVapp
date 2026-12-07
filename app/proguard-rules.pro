-keep class com.github.catvod.** { *; }
-keep class org.conscrypt.** { *; }
-keepclassmembers class com.shijie.tv.ShijieApplication {
    public java.io.File getCodeCacheDir();
}
-keep class org.kxml2.** { *; }
-keep class com.google.android.exoplayer2.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keepattributes Signature,*Annotation*
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.checkerframework.**
-dontwarn com.android.org.conscrypt.SSLParametersImpl
-dontwarn org.apache.harmony.xnet.provider.jsse.SSLParametersImpl
