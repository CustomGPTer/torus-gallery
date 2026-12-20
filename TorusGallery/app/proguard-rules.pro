-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# The Private album's encryption libraries.
-dontwarn javax.naming.**
-dontwarn org.bouncycastle.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn com.google.api.client.**
-dontwarn org.joda.time.**
-dontwarn com.google.crypto.tink.**

# ONNX Runtime (faces): its native code finds these classes, fields and methods by name.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
