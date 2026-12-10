# Reglas de ProGuard/R8 para OpenCC.

# Mapsforge carga temas y renderizadores por reflexión y referencia clases de escritorio (AWT).
-keep class org.mapsforge.** { *; }
-dontwarn org.mapsforge.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**

# osmdroid
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**

# Interfaz AIDL del servicio de BRouter.
-keep class btools.routingapp.** { *; }
