-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses
-renamesourcefileattribute SourceFile
-keep class dev.verdant.** { *; }
-dontwarn org.slf4j.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.osgi.**
-dontwarn org.objectweb.asm.**

# Upstream's rule: keeps R8 from over-optimising Hilt entry-point constructors, which caused a
# StackOverflowError with proguard-android-optimize.txt.
-keepclassmembers,allowobfuscation class * {
    @dagger.hilt.internal.GeneratedEntryPoint <init>(...);
}
-keep,allowobfuscation @dagger.hilt.android.AndroidEntryPoint class *
