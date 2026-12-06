# Правила R8 для Nexo VPN

# Ядро Xray (gomobile): Go вызывает Java-методы и классы по именам через JNI.
-keep class go.** { *; }
-keep class libv2ray.** { *; }
-keep class * implements libv2ray.CoreCallbackHandler { *; }
-keepclasseswithmembernames class * { native <methods>; }

# kotlinx.serialization: модели состояния сохраняются в JSON по именам полей.
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-dontnote kotlinx.serialization.**
-keep,includedescriptorclasses class app.nexo.vpn.**$$serializer { *; }
-keepclassmembers class app.nexo.vpn.** {
    *** Companion;
}
-keepclasseswithmembers class app.nexo.vpn.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class app.nexo.vpn.data.** { *; }

# Сканер QR-кодов
-keep class com.journeyapps.barcodescanner.** { *; }
-dontwarn com.google.zxing.**

# Читаемые стектрейсы в отчётах о падениях
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile
