# Tapwing ProGuard / R8 rules
-keep class com.tapwing.keyboard.ime.TapwingInputMethodService { *; }
-keep class com.tapwing.keyboard.settings.SettingsActivity { *; }
-keep class com.tapwing.keyboard.ocr.ScanTextActivity { *; }
-keep class com.tapwing.keyboard.sync.SyncQrScannerActivity { *; }
-keep class com.tapwing.keyboard.ime.PermissionBridgeActivity { *; }

# Keep Room databases (e.g. WorkDatabase_Impl), Startup initializers & WorkManager workers under R8 full mode
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class androidx.work.impl.WorkDatabase* { *; }
-keep class * implements androidx.startup.Initializer {
    <init>();
    java.lang.Object create(android.content.Context);
    java.util.List dependencies();
}
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep Firebase/ML Kit ComponentRegistrar constructors & getComponents() under AGP 9 / R8 full mode
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
    java.util.List getComponents();
}
-keep class com.google.mlkit.common.internal.** { *; }
-keep class com.google.mlkit.vision.common.internal.** { *; }
-keep class com.google.mlkit.vision.text.** { *; }
-keep class com.google.mlkit.genai.** { *; }
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn androidx.camera.**
-dontwarn com.google.ai.edge.litertlm.**

# Keep Llamatik native JNI bridges (Whisper & Llama)
-keep class com.llamatik.library.** { *; }
-keepclassmembers class com.llamatik.library.platform.GenStream { *; }
-dontwarn com.llamatik.library.**

# Keep Sherpa-ONNX JNI & Kotlin config classes
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**
-dontwarn org.apache.commons.compress.**

# Keep DataStore & Kotlin coroutines metadata
-keepclassmembers class * {
    @androidx.annotation.Keep <methods>;
}

# Strip verbose & debug logging in release builds for smaller DEX & faster execution
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
