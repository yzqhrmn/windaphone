# Release builds run R8 to drop the parts of the libraries this app never calls.
#
# The app's own code is kept whole and unrenamed. Settings, tiles and backups are saved with
# Gson by field name, several screens are reached by reflection (the input method, the car
# service, widgets named in the manifest), and resources are looked up by name - so
# renaming or pruning inside rocks.gorjan.gokixp would break saved data rather than just
# making the APK smaller. Only the libraries are shrunk.
-dontobfuscate
-keep class rocks.gorjan.gokixp.** { *; }

# Gson reads generic types (TypeToken) and field annotations at run time.
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken

# Vosk reaches its native library through JNA, which finds classes and methods by name.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**

# Readable stack traces from release builds.
-keepattributes SourceFile,LineNumberTable
