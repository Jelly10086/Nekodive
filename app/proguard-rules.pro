# Keep line numbers and source file names for readable crash stack traces.
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions

# Root daemon spawned out-of-process via `app_process / io.bk.nekodive.engine.root.RootDaemonServer`.
-keep class io.bk.nekodive.engine.root.RootDaemonServer {
    public static void main(java.lang.String[]);
    public static final java.lang.String SOCKET_NAME;
    public *;
}

# Shizuku IPC UserService and AIDL Binder stubs.
-keep class io.bk.nekodive.engine.shizuku.ShizukuUserService {
    public <init>(...);
    public *;
}
-keep class io.bk.nekodive.engine.shizuku.IShizukuAgentService** { *; }
-keep class rikka.shizuku.** { *; }
-keep class dev.rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn dev.rikka.shizuku.**

# Hidden API bypass uses Unsafe/reflection on ART internals.
-keep class org.lsposed.hiddenapibypass.** { *; }

# Keep Android entry points referenced by the manifest.
-keep class io.bk.nekodive.NekoDiveApp { *; }
-keep class io.bk.nekodive.MainActivity { *; }
-keep class io.bk.nekodive.engine.accessibility.NekoDiveAccessibilityService { *; }
-keep class io.bk.nekodive.overlay.AgentOverlayService { *; }
-keep class io.bk.nekodive.model.skydive.SkydiveSessionService { *; }

# Kotlinx Serialization runtime metadata and generated serializers.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.bk.nekodive.**$$serializer { *; }
-keepclassmembers class io.bk.nekodive.** {
    *** Companion;
}
-keepclasseswithmembers class io.bk.nekodive.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# WebRTC native JNI callbacks and reflective video/audio codec discovery.
-keep class org.webrtc.** { *; }
-keep class io.getstream.webrtc.** { *; }
-dontwarn org.webrtc.**
-dontwarn io.getstream.webrtc.**

# OkHttp optional platform integrations.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
