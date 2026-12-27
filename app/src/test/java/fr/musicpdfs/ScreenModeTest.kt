package fr.musicpdfs

import android.content.Context
import android.net.Uri
import fr.musicpdfs.screen.ScreenHomeActivity
import fr.musicpdfs.screen.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Mode normal ou mode télé : ce qui s'ouvre, ce qui est envoyé, ce qui passe d'un appareil à l'autre. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenModeTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun opened(a: android.app.Activity) = shadowOf(a).nextStartedActivity?.component?.className

    @Test fun tabletStaysAsItWas() {
        prefs.edit().putBoolean("dmx_on", true).putBoolean("tv_on", true).commit()
        val h = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        assertFalse(ScreenMode.on(app)); assertFalse(h.isFinishing); assertNull(opened(h))
        assertTrue(Lights.enabled(app)); assertTrue(Tv.enabled(app))
    }

    @Test fun screenModeIsRememberedSendsNothingAndCanBeLeft() {
        prefs.edit().putBoolean("dmx_on", true).putBoolean("tv_on", true).commit()
        val tv = Robolectric.buildActivity(TvActivity::class.java).setup().get()
        ScreenMode.switch(tv, true)
        assertEquals(ScreenHomeActivity::class.java.name, opened(tv))
        assertFalse(Lights.enabled(app)); assertFalse(Tv.enabled(app))
        val h = Robolectric.buildActivity(HomeActivity::class.java).create().get() // ouverture suivante
        assertTrue(h.isFinishing); assertEquals(ScreenHomeActivity::class.java.name, opened(h))
        val s = Robolectric.buildActivity(ScreenHomeActivity::class.java).create().get()
        ScreenMode.switch(s, false)
        assertEquals(HomeActivity::class.java.name, opened(s))
        assertTrue(Lights.enabled(app)); assertTrue(Tv.enabled(app)) // les réglages n'ont pas bougé
    }

    @Test fun androidTvOpensInScreenModeUntilToldOtherwise() {
        shadowOf(app.packageManager).setSystemFeature("android.software.leanback", true)
        assertTrue(ScreenMode.on(app))
        ScreenMode.switch(Robolectric.buildActivity(ScreenHomeActivity::class.java).create().get(), false)
        assertFalse(ScreenMode.on(app))
    }

    @Test fun backupsDoNotCarryTheMode() {
        Store.init(app)
        val f = File(app.cacheDir, "mode.zip")
        Backup.buildFile(app, f, Backup.ALL) { _, _ -> } // sauvegarde de la tablette
        ScreenMode.switch(Robolectric.buildActivity(TvActivity::class.java).setup().get(), true)
        Settings(app).put(Settings.OPACITY, 70)
        for (replace in listOf(false, true)) Backup.apply(app, Backup.unpack(app, Uri.fromFile(f)), replace)
        assertTrue(ScreenMode.on(app)); assertEquals(70, Settings(app).opacity)
        Backup.buildFile(app, f, Backup.ALL) { _, _ -> } // et celle de l'écran n'emporte rien du mode télé
        val data = Backup.unpack(app, Uri.fromFile(f)).data.toString()
        assertFalse(data.contains("screen")); assertFalse(data.contains("opacity"))
    }
}
