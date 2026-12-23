package com.kc.board.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.kc.board.R
import com.kc.board.shared.audio.CueMixer
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.Foundation.NSBundle

/**
 * The same samples and mixing rules as Android. As there, a phone set to silent still hears the table: players turn the
 * sound off in the app or with the volume keys. It mixes with the player's own music.
 */
private class IosSound(private val context: Context, private val settings: SharedPreferences) : StudioSound {
    private val playing = mutableMapOf<Int, AVAudioPlayer>()
    private val idle = mutableMapOf<StudioCue, MutableList<AVAudioPlayer>>()
    private var serial = 0
    private val mixer = CueMixer({ cue, gain ->
        // Not entry by entry: here, unlike on Android, an entry may not be read once the map has changed.
        playing.values.removeAll { !it.playing }
        val ready = idle.getOrPut(cue) { mutableListOf() }
        val player = ready.firstOrNull { !it.playing } ?: load(cue)?.also { ready += it }
        if (player == null) 0 else {
            player.volume = gain
            player.currentTime = 0.0
            if (player.play()) (++serial).also { playing[it] = player } else 0
        }
    }, { id -> playing.remove(id)?.stop() })
    private val preferenceChange = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if ((key == "sound" || key == "volume") && volume() <= 0f) mixer.stopAll()
    }

    init {
        AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionCategoryOptionMixWithOthers, null)
        StudioCue.entries.forEach { cue -> load(cue)?.let { idle[cue] = mutableListOf(it) } }
        settings.registerOnSharedPreferenceChangeListener(preferenceChange)
    }

    private fun load(cue: StudioCue): AVAudioPlayer? =
        NSBundle.mainBundle.URLForResource(R.raw.names[cue.sample], "wav")
            ?.let { AVAudioPlayer(contentsOfURL = it, error = null) }?.apply { prepareToPlay() }

    private fun volume() = if (settings.getBoolean("sound", true)) soundVolume(context) else 0f

    override fun play(cue: StudioCue) {
        val volume = volume()
        if (volume > 0f) mixer.play(cue, SystemClock.uptimeMillis(), volume)
    }

    fun close() {
        mixer.stopAll()
        settings.unregisterOnSharedPreferenceChangeListener(preferenceChange)
    }
}

@Composable
internal fun StudioAudio(prefs: SharedPreferences, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val sound = remember(context, prefs) { IosSound(context, prefs) }
    DisposableEffect(sound) { onDispose { sound.close() } }
    CompositionLocalProvider(LocalStudioAudio provides sound, content = content)
}
