package com.example.smartcitydigibank

import android.os.FileObserver
import android.widget.TextView
import java.io.File

/** Show database file activity separately from the signed command results in Room. */
class JournalObserver(private val database: File, private val status: TextView) :
    FileObserver(requireNotNull(database.parentFile), FileObserver.MODIFY or FileObserver.MOVED_TO or FileObserver.CREATE) {
    private val files = setOf(database.name, database.name + "-wal", database.name + "-journal")
    private val refresh = Runnable {
        status.text = status.context.getString(R.string.storage_change, System.currentTimeMillis())
    }

    override fun onEvent(event: Int, path: String?) {
        if (path != null && path in files) {
            status.removeCallbacks(refresh)
            status.postDelayed(refresh, 150)
        }
    }

    fun close() {
        stopWatching()
        status.removeCallbacks(refresh)
    }
}
