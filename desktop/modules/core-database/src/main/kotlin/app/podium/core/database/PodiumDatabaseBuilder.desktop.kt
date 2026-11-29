package app.podium.core.database

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

// Desktop version of core/database/.../PodiumDatabaseBuilder.android.kt: the same file layout,
// under Podium's data folder (see Context).

internal fun openPodiumDatabase(context: Context): PodiumDatabase {
    val file = context.getDatabasePath(PodiumDatabase.FILE_NAME)
    file.parentFile?.mkdirs()
    DatabaseBackup.beforeOpen(file, PodiumDatabase.VERSION)
    return Room.databaseBuilder<PodiumDatabase>(name = file.absolutePath)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addCallback(Fts.Callback)
        .build()
}

internal fun openInMemoryPodiumDatabase(@Suppress("UNUSED_PARAMETER") context: Context): PodiumDatabase =
    Room.inMemoryDatabaseBuilder<PodiumDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addCallback(Fts.Callback)
        .build()
