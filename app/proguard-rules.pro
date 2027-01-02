# Preserve line numbers for retracing internal/release stack traces with mapping.txt
# while stripping original source filenames.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# firebase-components:16.1.0 only keeps ComponentRegistrar class names without <init>(),
# so R8 full mode strips the no-arg constructors that ML Kit ComponentDiscovery calls reflectively.
-keepclassmembers class * implements com.google.firebase.components.ComponentRegistrar {
  <init>();
}

# room-runtime:2.6.1 (via work-runtime:2.10.1) only keeps RoomDatabase class names without <init>(),
# so R8 full mode strips WorkDatabase_Impl.<init>() that Room calls reflectively on startup.
-keepclassmembers class * extends androidx.room.RoomDatabase {
  <init>();
}
