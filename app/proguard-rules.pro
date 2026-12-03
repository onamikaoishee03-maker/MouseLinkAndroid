-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Preserve kotlinx.serialization protocol & settings models
-keep class com.tuhinislam.mouselink.core.protocol.** { *; }
-keep class com.tuhinislam.mouselink.core.data.** { *; }
-keepclassmembers class com.tuhinislam.mouselink.core.protocol.** { *; }
-keepclassmembers class com.tuhinislam.mouselink.core.data.** { *; }

-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    <init>(android.app.Application);
}

-dontwarn kotlinx.serialization.**
-dontwarn java.lang.invoke.*
