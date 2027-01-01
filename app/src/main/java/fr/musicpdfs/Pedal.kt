package fr.musicpdfs

import android.os.Build
import android.view.InputDevice
import android.view.KeyEvent

/** La pédale Bluetooth (vue par Android comme un clavier) : ses touches, et les appareils branchés. */
object Pedal {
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
