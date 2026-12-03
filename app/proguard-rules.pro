# BouncyCastle is used purely via static ASN.1/X.509 certificate builders (no JCA provider reflection),
# allowing R8 to tree-shake >95% of unused crypto algorithms and keep classes.dex compact & fast to verify.
-dontwarn org.bouncycastle.**

# Keep Room database, entities, DAOs & WorkManager worker constructors
-keep @androidx.room.Entity class com.soraguard.app.data.** { *; }
-keep @androidx.room.Dao interface com.soraguard.app.data.** { *; }
-keep class com.soraguard.app.data.SoraGuardDatabase* { *; }
-keep class com.soraguard.app.filter.FilterUpdateWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.soraguard.app.util.AppUpdateCheckWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
