package fr.musicpdfs

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock

/**
 * Écoute du micro pour l'effet « Suit la musique » : un niveau de 0 à 1 qui monte d'un coup sur chaque attaque
 * (caisse claire, grosse caisse, accord…) et redescend ensuite. Le gain se règle tout seul : on compare au bruit de fond
 * et aux crêtes récentes, donc ça marche aussi bien au salon qu'en concert.
 * Rien n'est enregistré : le son est lu, mesuré et oublié aussitôt.
 */
object Sound {
    /** Niveau actuel (0 = silence, 1 = crête). Modifiable dans les tests. */
    @Volatile var level: Float = 0f
    /** Faux si le micro n'est pas autorisé ou pas disponible : l'effet reste alors allumé fixe. */
    @Volatile var available: Boolean = false
    @Volatile private var running = false
    /** Change à chaque démarrage : un ancien fil d'écoute s'arrête tout seul. */
    @Volatile private var gen = 0
    private var thread: Thread? = null

    fun allowed(ctx: Context) = Build.VERSION.SDK_INT < 23 ||
        ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    @Synchronized fun start(ctx: Context) {
        if (running) return
        if (!allowed(ctx)) { available = false; return }
        running = true
        val g = ++gen
        thread = Thread({ loop(g) }, "lights-mic").also { it.isDaemon = true; it.start() }
    }

    @Synchronized fun stop() {
        running = false
        gen++
        thread = null
        available = false
        level = 0f
    }

    private fun loop(g: Int) {
        val rate = 22050
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4096))
        } catch (e: Exception) { null }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) { rec?.release(); if (g == gen) { available = false; running = false }; return }
        val buf = ShortArray(rate / 50)  // 20 ms
        var floor = 0.0; var peak = 0.0; var env = 0.0
        var last = SystemClock.elapsedRealtime()
        try {
            rec.startRecording()
            available = true
            while (running && g == gen) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                var sum = 0.0
                for (i in 0 until n) { val v = buf[i].toDouble(); sum += v * v }
                val rms = Math.sqrt(sum / n)
                val now = SystemClock.elapsedRealtime(); val dt = (now - last).coerceIn(1, 200) / 1000.0; last = now
                val r = step(rms, floor, peak, env, dt)
                floor = r[0]; peak = r[1]; env = r[2]
                level = env.toFloat()
            }
        } catch (e: Exception) {
        } finally {
            try { rec.stop() } catch (e: Exception) {}
            rec.release()
            if (g == gen) { available = false; level = 0f }
        }
    }

    /**
     * Une mesure de plus : renvoie (bruit de fond, crête, niveau). Le fond suit lentement les creux, la crête
     * retombe doucement, et le niveau monte tout de suite puis redescend en ~0,25 s.
     */
    fun step(rms: Double, floor0: Double, peak0: Double, env0: Double, dt: Double): DoubleArray {
        val floor = if (rms < floor0 || floor0 == 0.0) rms else floor0 + (rms - floor0) * minOf(1.0, dt / 3.0)
        val peak = maxOf(rms, peak0 * Math.exp(-dt / 4.0), floor + 300.0)
        val x = ((rms - floor) / (peak - floor)).coerceIn(0.0, 1.0)
        val target = x * x * (3 - 2 * x)  // courbe douce : le bruit reste sombre, les coups ressortent
        val env = if (target > env0) target else env0 + (target - env0) * minOf(1.0, dt / 0.12)
        return doubleArrayOf(floor, peak, env)
    }
}
