-keepclassmembers class ru.teaform.app.** {
    *** Companion;
}
-keepclassmembers class ru.teaform.app.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep class ru.teaform.app.data.TeaDatabase_Impl { <init>(); }
-keep class ru.teaform.app.SyncWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }
