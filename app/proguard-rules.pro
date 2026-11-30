# Room: сущности, DAO и база данных
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

# WorkManager и BroadcastReceiver
-keep class * extends androidx.work.CoroutineWorker { *; }
-keep class * extends android.content.BroadcastReceiver { *; }

# ML Kit и CameraX
-keep class com.google.mlkit.** { *; }
-keep class androidx.camera.** { *; }
