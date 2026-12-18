# PresenterCast Android R8 / ProGuard Keep Rules

# Keep kotlinx.serialization generated serializers & companion objects
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.presentercast.**$$serializer { *; }
-keepclassmembers class com.presentercast.** {
    *** Companion;
}
-keepclasseswithmembers class com.presentercast.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep enum com.presentercast.** { *; }

# Keep MediaPipe JNI / Tasks Vision classes & native callbacks
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.protobuf.**
-dontwarn com.google.auto.value.**
-dontwarn autovalue.shaded.**
-dontwarn javax.annotation.processing.**
-dontwarn javax.lang.model.**

# Keep Android components declared in AndroidManifest.xml
-keep class com.presentercast.PresenterCastApp { *; }
-keep class com.presentercast.ui.MainActivity { *; }
-keep class com.presentercast.recording.ProjectionConsentActivity { *; }
-keep class com.presentercast.recording.RecordingService { *; }
-keep class com.presentercast.overlay.LiveWriterActivity { *; }
-keep class com.presentercast.overlay.PresenterOverlayService { *; }

# Keep AndroidX BiometricPrompt callbacks and crypto classes
-keep class androidx.biometric.** { *; }
-dontwarn androidx.biometric.**
