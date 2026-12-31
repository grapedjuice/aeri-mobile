package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.io.IOException

/** A JSON file written whole: to a temporary file first, then moved over the old one. */
class JsonFile(private val file: () -> File) {
    fun read(): JsonElement? = try {
        val f = file()
        if (f.exists()) TrackJson.read(f.readText()) else null
    } catch (_: IOException) {
        null
    }

    fun write(v: JsonElement) {
        try {
            val f = file()
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(TrackJson.write(v))
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        } catch (_: IOException) {
            // A full disk only costs what was not saved.
        }
    }

    fun delete() {
        file().delete()
    }
}

/** Songs played on this phone, newest first, each once, at most [max]. */
object HistoryList {
    const val MAX = 200

    fun record(list: List<Track>, t: Track, max: Int = MAX): List<Track> =
        (listOf(t) + list.filter { it.id != t.id }).take(max)
}

/**
 * The phone's own play history: what played, newest first, kept to [HistoryList.MAX] songs.
 * Recorded by the playback service; read once off the main thread.
 */
class History(private val path: () -> File) {
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val file = JsonFile(path)
    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()
    private var loaded = false

    init {
        scope.launch { load() }
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val saved = TrackJson.decodeList(file.read())
        // Plays recorded while this loaded come first.
        _tracks.value = (_tracks.value + saved).distinctBy { it.id }.take(HistoryList.MAX)
    }

    fun record(t: Track) {
        if (t.id.isEmpty()) return
        _tracks.value = HistoryList.record(_tracks.value, t)
        scope.launch {
            load()
            save()
        }
    }

    /** Takes the songs [ids] out. */
    fun remove(ids: Set<String>) {
        if (ids.isEmpty()) return
        scope.launch {
            load()
            _tracks.value = _tracks.value.filter { it.id !in ids }
            save()
        }
    }

    /** Puts [t] back where it was: before the first song that [older] says played before it. Not when it is there. */
    fun putBack(t: Track, older: (Track) -> Boolean) {
        scope.launch {
            load()
            val list = _tracks.value
            if (list.any { it.id == t.id }) return@launch
            val at = list.indexOfFirst(older).takeIf { it >= 0 } ?: list.size
            _tracks.value = (list.take(at) + t + list.drop(at)).take(HistoryList.MAX)
            save()
        }
    }

    private fun save() {
        file.write(TrackJson.encodeList(_tracks.value))
    }

    fun clear() {
        _tracks.value = emptyList()
        scope.launch {
            file.delete()
            // The count file an older version kept, with the counts it kept. Nothing reads it now.
            File(path().parentFile, "play_counts.json").delete()
        }
    }
}
