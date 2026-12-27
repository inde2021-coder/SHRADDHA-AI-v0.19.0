# ONNX Runtime uses JNI to bind Java wrappers to native runtime symbols.
-keep class ai.onnxruntime.** { *; }

# Preserve runtime-visible annotations and generic signatures used by Android libraries.
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# WorkManager creates its Room database implementation by class name and
# invokes its no-argument constructor reflectively during app startup.
# R8 must preserve both the generated implementation name and constructor.
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class androidx.work.impl.WorkDatabase { *; }
