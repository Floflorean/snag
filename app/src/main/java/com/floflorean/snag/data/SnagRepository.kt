package com.floflorean.snag.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Crash-safe JSON persistence backed by AtomicFile, a write Mutex, and .corrupt quarantine backup.
 */
class SnagRepository(context: Context) {

    private val stateFile = File(context.applicationContext.filesDir, "snag_state.json")
    private val atomicFile = AtomicFile(stateFile)
    private val corruptBackupFile = File(context.applicationContext.filesDir, "snag_state.json.corrupt")
    private val mutex = Mutex()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    suspend fun load(): SnagState = mutex.withLock {
        withContext(Dispatchers.IO) {
            readUnsafe()
        }
    }

    suspend fun update(transform: (SnagState) -> SnagState): SnagState = mutex.withLock {
        withContext(Dispatchers.IO + NonCancellable) {
            val current = readUnsafe()
            val updated = transform(current)
            writeUnsafe(updated)
            updated
        }
    }

    private fun readUnsafe(): SnagState {
        if (!stateFile.exists()) return SnagState()
        val raw = runCatching {
            atomicFile.readFully().toString(Charsets.UTF_8)
        }.getOrNull() ?: return SnagState()
        if (raw.isBlank()) return SnagState()
        return runCatching {
            json.decodeFromString<SnagState>(raw)
        }.getOrElse {
            runCatching {
                stateFile.copyTo(corruptBackupFile, overwrite = true)
            }
            SnagState()
        }
    }

    private fun writeUnsafe(state: SnagState) {
        val bytes = json.encodeToString(state).toByteArray(Charsets.UTF_8)
        val stream = atomicFile.startWrite()
        try {
            stream.write(bytes)
            stream.flush()
            atomicFile.finishWrite(stream)
        } catch (t: Throwable) {
            atomicFile.failWrite(stream)
            throw t
        }
    }
}
