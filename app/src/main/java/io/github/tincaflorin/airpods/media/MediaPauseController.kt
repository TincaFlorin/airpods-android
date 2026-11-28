package io.github.tincaflorin.airpods.media

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import io.github.tincaflorin.airpods.protocol.AapProtocol.EAR_IN_CASE
import io.github.tincaflorin.airpods.protocol.AapProtocol.EAR_IN_EAR
import io.github.tincaflorin.airpods.protocol.AapProtocol.EAR_OUT_OF_EAR

/**
 * Auto-pauses active media via Android's AudioManager media key events when an earbud
 * is removed and resumes only if this controller paused playback.
 */
class MediaPauseController(context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var lastEars: Pair<Int, Int>? = null
    private var pausedByUs = false

    fun onEarDetection(ears: Pair<Int, Int>, autoPauseEnabled: Boolean) {
        val (primary, secondary) = ears
        val bothIn = primary == EAR_IN_EAR && secondary == EAR_IN_EAR
        val anyIn = primary == EAR_IN_EAR || secondary == EAR_IN_EAR
        val bothInCase = primary == EAR_IN_CASE && secondary == EAR_IN_CASE

        if (!autoPauseEnabled) {
            pausedByUs = false
        } else {
            val prev = lastEars
            if (prev == null) {
                val halfRemoved = (primary == EAR_IN_EAR && secondary == EAR_OUT_OF_EAR) ||
                    (primary == EAR_OUT_OF_EAR && secondary == EAR_IN_EAR)
                if (halfRemoved) pauseIfPlaying()
            } else {
                val prevBothIn = prev.first == EAR_IN_EAR && prev.second == EAR_IN_EAR
                val prevAnyIn = prev.first == EAR_IN_EAR || prev.second == EAR_IN_EAR
                if ((prevBothIn && !bothIn) || (prevAnyIn && !anyIn)) {
                    pauseIfPlaying()
                } else if ((!prevBothIn && bothIn) || (!prevAnyIn && anyIn)) {
                    resumeIfPausedByUs()
                }
            }
            if (bothInCase) {
                pausedByUs = false
            }
        }
        lastEars = ears
    }

    fun reset() {
        lastEars = null
        pausedByUs = false
    }

    private fun pauseIfPlaying() {
        if (audioManager?.isMusicActive == true) {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            pausedByUs = true
        }
    }

    private fun resumeIfPausedByUs() {
        if (pausedByUs) {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            pausedByUs = false
        }
    }

    private fun dispatchMediaKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        audioManager?.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager?.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }
}
