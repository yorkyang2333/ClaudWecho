package com.yorkyang2333.claudwecho.data

import androidx.core.content.edit
import android.content.Context
import android.content.SharedPreferences
import com.yorkyang2333.claudwecho.data.api.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class PlaybackStateManager(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("playback_state", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    val currentTrackId = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)
    val isPersonalFmMode = kotlinx.coroutines.flow.MutableStateFlow(false)

    private data class QueueSnapshot(val songs: List<Song>, val index: Int)

    private val pendingSaves = Channel<QueueSnapshot>(Channel.CONFLATED)

    init {
        CoroutineScope(Dispatchers.IO).launch {
            var savedSongs: List<Song>? = null
            for ((songs, index) in pendingSaves) {
                try {
                    val encoded = if (savedSongs !== songs) json.encodeToString(songs) else null
                    prefs.edit {
                        if (encoded != null) putString("last_playlist", encoded)
                        putInt("last_index", index)
                    }
                    savedSongs = songs
                } catch (e: kotlinx.serialization.SerializationException) {
                    android.util.Log.w("PlaybackStateManager", "Could not save playback queue", e)
                }
            }
        }
    }

    fun saveState(songs: List<Song>, index: Int) {
        pendingSaves.trySend(QueueSnapshot(songs, index))
    }

    fun getLastPlaylist(): List<Song>? {
        val jsonStr = prefs.getString("last_playlist", null) ?: return null
        return try {
            json.decodeFromString<List<Song>>(jsonStr)
        } catch (e: Exception) {
            null
        }
    }

    fun getLastIndex(): Int {
        return prefs.getInt("last_index", 0)
    }

    fun savePlaybackMode(repeatMode: Int, shuffleMode: Boolean) {
        prefs.edit {
            putInt("repeat_mode", repeatMode)
            putBoolean("shuffle_mode", shuffleMode)
        }
    }

    fun getRepeatMode(): Int {
        return prefs.getInt("repeat_mode", androidx.media3.common.Player.REPEAT_MODE_ALL)
    }

    fun getShuffleMode(): Boolean {
        return prefs.getBoolean("shuffle_mode", false)
    }
}
