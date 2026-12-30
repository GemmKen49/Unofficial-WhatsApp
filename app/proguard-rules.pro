# R8 rules for the release build.

# UniFFI bindings call into Rust through JNA: keep the generated classes and everything JNA reflects on.
-keep class uniffi.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class * implements com.sun.jna.Callback { *; }
-keepclassmembers class * extends com.sun.jna.Structure { public *; }
-dontwarn java.awt.**
-dontwarn javax.annotation.**

# Readable crash reports (the in-app crash viewer shows stack traces).
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*
-renamesourcefileattribute SourceFile

# Room entities / DAOs are used through generated code; Media3 and Compose ship their own consumer rules.
-keep class com.classic.whatsapp.data.*Entity { *; }
