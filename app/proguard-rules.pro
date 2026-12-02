# Keep manifest components and classes referenced by name.
-keep class app.aether.AetherApp { *; }
-keep class app.aether.MainActivity { *; }
-keep class app.aether.ui.account.SignInActivity { *; }
-keep class app.aether.ui.account.SpotifySignInActivity { *; }
-keep class app.aether.update.UpdateInstallReceiver { *; }
-keep class app.aether.widget.MediaWidgetSquare { *; }
-keep class app.aether.widget.MediaWidgetWide { *; }
-keep class app.aether.widget.WidgetActions { *; }
-keep class app.aether.player.PlaybackService { *; }
-keep class app.aether.player.KeepService { *; }

# Google Cast instantiates OptionsProvider via manifest metadata string.
-keep class app.aether.cast.CastOptions { *; }

# Custom Media3 ALAC decoder and JNI/FFI classes.
-keep class org.nift4.alacdecoder.** { *; }
-keep class com.beatofthedrum.alacdecoder.** { *; }

# JNI entrypoints implemented in libaether_analysis.so and libaether_loopmix.so.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-keep class app.aether.player.automix.TrackFeatures { *; }
-keep class app.aether.player.automix.TrackFeatures$* { *; }
-keep class app.aether.player.automix.LoopMixRenderer { *; }
-keep class app.aether.player.automix.LoopMixRenderer$* { *; }

# WebView JS bridge in SpotifyToken.TokenBridge.
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# kotlinx.serialization generated serializers and companions.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keep,includedescriptorclasses class app.aether.**$$serializer { *; }
-keepclassmembers class app.aether.** {
    *** Companion;
}
-keepclasseswithmembers class app.aether.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room3 generated database implementations and BundledSQLiteDriver JNI.
-keep class * extends androidx.room3.RoomDatabase
-keep class * extends androidx.room3.RoomDatabase$Callback
-keep class androidx.sqlite.driver.bundled.** { *; }

# Embedded HTTP server for Cast local streaming.
-keep class fi.iki.elonen.** { *; }

# Optional desktop/JDK packages referenced by shared HTTP/OkHttp libraries.
-dontwarn java.lang.management.**
-dontwarn javax.naming.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
