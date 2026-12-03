package app.podium.core.database

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers

// Android-only: opening the database (the desktop build has its own PodiumDatabaseBuilder.desktop.kt).

internal fun openPodiumDatabase(context: Context): PodiumDatabase {
    val file = context.getDatabasePath(PodiumDatabase.FILE_NAME)
    DatabaseBackup.beforeOpen(file, PodiumDatabase.VERSION)
    return Room.databaseBuilder(context, PodiumDatabase::class.java, file.absolutePath)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addCallback(Fts.Callback)
        .build()
}

internal fun openInMemoryPodiumDatabase(context: Context): PodiumDatabase =
    Room.inMemoryDatabaseBuilder(context, PodiumDatabase::class.java)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addCallback(Fts.Callback)
        .build()
