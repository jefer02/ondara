# Reglas base para cuando se active R8 (ver AGENT.md, decisión sobre release).
-keepattributes *Annotation*, InnerClasses, Signature
-keep class org.mozilla.javascript.** { *; }
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.mozilla.javascript.tools.**
-dontwarn javax.script.**
-dontwarn java.beans.**
-dontwarn org.slf4j.**
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class app.ondara.** { kotlinx.serialization.KSerializer serializer(...); }

# Los serializadores de companions y sus tipos genéricos necesitan el contexto de anidación en full mode.
-keepattributes EnclosingMethod
-keepclassmembers class app.ondara.** {
    static ** Companion;
}
# Los motores de Ktor se pueden cargar mediante ServiceLoader.
-keep,allowoptimization class * implements io.ktor.client.engine.HttpClientEngineContainer {
    public <init>();
}
# Room resuelve el nombre de la implementación generada a partir del nombre de la base de datos.
-keepnames class * extends androidx.room.RoomDatabase
-keep,allowoptimization class app.ondara.**_Impl extends androidx.room.RoomDatabase { <init>(); }
# Hilt enlaza las inyecciones en compilación. Sus reglas de consumidor conservan los puntos de entrada.
# Media3 descubre módulos de decodificación opcionales por nombre.
-keep,allowoptimization class androidx.media3.decoder.** implements androidx.media3.exoplayer.Renderer { public <init>(...); }
# El optimizador de Rhino enlaza con jdk.dynalink, que solo existe en la JVM de escritorio; en Android no se usa.
-dontwarn jdk.dynalink.**
# JNI resuelve las funciones nativas por nombre (Java_paquete_Clase_metodo): no se pueden renombrar ni la clase ni el método.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
# El decodificador FFmpeg (Jellyfin) se carga por nombre desde DefaultRenderersFactory y declara métodos nativos.
-keep,allowoptimization class androidx.media3.decoder.ffmpeg.** { native <methods>; public <init>(...); }
