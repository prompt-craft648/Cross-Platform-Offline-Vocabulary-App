# ONNX Runtime Android JNI classes & native bindings (1.22.0)
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Kotlinx Serialization models & generated $$serializer classes
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.beizeng.wordapp.model.**$$serializer { *; }
-keepclassmembers class com.beizeng.wordapp.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.beizeng.wordapp.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.beizeng.wordapp.model.** { *; }
-keep class com.beizeng.wordapp.data.BuiltInBookPack** { *; }
-keep class com.beizeng.wordapp.data.BuiltInRichItem** { *; }
-keep class com.beizeng.wordapp.audio.PiperAudioConfig** { *; }
-keep class com.beizeng.wordapp.audio.PiperInferenceConfig** { *; }
-keep class com.beizeng.wordapp.audio.PiperVoiceConfig** { *; }

# Room Database entities, projections & generated implementations
-keep class * extends androidx.room.RoomDatabase
-keep class com.beizeng.wordapp.data.db.** { *; }
-dontwarn androidx.room.paging.**

# Foreground MediaSession Service
-keep class com.beizeng.wordapp.audio.WalkmanRadioService { *; }
-keep class androidx.media.session.MediaButtonReceiver { *; }
