package fr.musicpdfs

import android.os.Build
import android.os.Handler
import android.view.InputDevice
import android.view.KeyEvent

/** La pédale Bluetooth (vue par Android comme un clavier) : ses touches, et les appareils branchés. */
object Pedal {
    /** Au-delà, ce n'est plus un appui pour tourner la page : le pied reste posé. */
    const val HOLD_MS = 400L
    fun isNext(code: Int) = code == KeyEvent.KEYCODE_PAGE_DOWN ||
        code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_DOWN ||
        code == KeyEvent.KEYCODE_SPACE || code == KeyEvent.KEYCODE_ENTER ||
        code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER ||
        code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_VOLUME_DOWN

    fun isPrev(code: Int) = code == KeyEvent.KEYCODE_PAGE_UP ||
        code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_UP ||
        code == KeyEvent.KEYCODE_MEDIA_PREVIOUS || code == KeyEvent.KEYCODE_VOLUME_UP ||
        code == KeyEvent.KEYCODE_DEL

    /** Touches qu'une tablette n'a pas elle-même (contrairement à ses boutons de volume). */
    private val OWN = intArrayOf(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_PAGE_UP)
    fun surelyPedal(code: Int) = code in OWN

    /** Pédales et claviers branchés (Bluetooth, USB). Avant Android 10, seulement ceux qu'on distingue des boutons de la tablette. */
    fun devices(): List<InputDevice> = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter { d ->
        !d.isVirtual && d.keyboardType != InputDevice.KEYBOARD_TYPE_NONE &&
            (if (Build.VERSION.SDK_INT >= 29) d.isExternal
            else d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC || d.hasKeys(*OWN).any { it })
    }

    /** Charge de sa pile en %, null si elle ne la donne pas (Android 12 et plus). */
    fun battery(d: InputDevice): Int? = if (Build.VERSION.SDK_INT < 31) null else try {
        d.batteryState.takeIf { it.isPresent && !it.capacity.isNaN() && it.capacity >= 0f }?.let { Math.round(it.capacity * 100) }
    } catch (e: Exception) { null }
}

/**
 * Appui court ou pied qui reste posé. Court : [turn] au relâchement. Posé depuis [Pedal.HOLD_MS] : [start], puis [stop] dès qu'il se lève,
 * sans tourner la page. Une pédale qui envoie appui et relâchement d'un coup tourne donc la page aussitôt.
 */
class PedalHold(private val main: Handler, private val turn: (next: Boolean) -> Unit, private val start: () -> Unit, private val stop: () -> Unit) {
    private var code = 0
    private var next = false
    private var waiting = false
    private var playing = false
    private val begin = Runnable { if (waiting) { playing = true; start() } }

    /** Touche enfoncée (pas ses répétitions). [canHold] faux : rien à lancer, la page tourne sans attendre le relâchement. */
    fun down(c: Int, isNext: Boolean, canHold: Boolean) {
        // l'autre côté enfoncé entre-temps, ou un relâchement perdu : l'appui d'avant compte
        finish(turnPage = !playing)
        if (!canHold) { turn(isNext); return }
        code = c; next = isNext; waiting = true
        main.postDelayed(begin, Pedal.HOLD_MS)
    }

    fun up(e: KeyEvent) {
        if (!waiting || e.keyCode != code) return
        // l'heure des touches fait foi : si l'appareil était occupé, le flash a pu partir sur un appui court
        finish(turnPage = !e.isCanceled && (!playing || e.eventTime - e.downTime < Pedal.HOLD_MS))
    }

    /** L'écran s'en va, la pédale se déconnecte : rien ne reste allumé. */
    fun cancel() = finish(turnPage = false)

    private fun finish(turnPage: Boolean) {
        if (!waiting) return
        main.removeCallbacks(begin)
        val was = playing
        waiting = false; playing = false
        if (was) stop()
        if (turnPage) turn(next)
    }
}
