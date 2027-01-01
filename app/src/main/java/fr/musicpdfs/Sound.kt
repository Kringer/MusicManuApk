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
    /** Crans du seuil (0 = tout compte … 9 = les plus gros coups seulement) et de la retombée (1 = sèche … 10 = longue). */
    const val MAX_GATE = 9
    const val MAX_FALL = 10
    /** Retombée d'origine (~0,12 s), celle des ambiances qui n'ont rien choisi. */
    const val FALL = 3
    /** Niveau du moment pour chaque seuil et chaque retombée : chaque LED prend le sien. Remplacé d'un bloc à chaque mesure. */
    @Volatile private var levels = FloatArray((MAX_GATE + 1) * MAX_FALL)
    private fun slot(gate: Int, fall: Int) = gate.coerceIn(0, MAX_GATE) * MAX_FALL + fall.coerceIn(1, MAX_FALL) - 1
    /** Niveau (0 à 1) avec ce seuil et cette retombée. */
    fun level(gate: Int, fall: Int): Float = levels[slot(gate, fall)]
    /** Niveau actuel sans seuil (0 = silence, 1 = crête). Modifiable dans les tests. */
    var level: Float
        get() = level(0, FALL)
        set(v) { levels = levels.copyOf().also { it[slot(0, FALL)] = v } }
    /** Faux si le micro n'est pas autorisé ou pas disponible : l'effet reste alors allumé fixe. */
    @Volatile var available: Boolean = false
    @Volatile private var running = false
    /** Change à chaque démarrage : un ancien fil d'écoute s'arrête tout seul. */
    @Volatile private var gen = 0
    private var thread: Thread? = null

    fun allowed(ctx: Context) = Build.VERSION.SDK_INT < 23 ||
        ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Qui écoute : les lumières qui jouent, et le niveau affiché dans l'atelier. Le micro s'arrête quand plus personne n'écoute. */
    private var playing = false
    private var watching = false
    @Synchronized fun start(ctx: Context) { playing = true; open(ctx) }
    @Synchronized fun stop() { playing = false; if (!watching) close() }
    @Synchronized fun watch(ctx: Context) { watching = true; open(ctx) }
    @Synchronized fun unwatch() { watching = false; if (!playing) close() }

    private fun open(ctx: Context) {
        if (running) return
        if (!allowed(ctx)) { available = false; return }
        running = true
        val g = ++gen
        thread = Thread({ loop(g) }, "lights-mic").also { it.isDaemon = true; it.start() }
    }

    private fun close() {
        running = false
        gen++
        thread = null
        available = false
        levels = FloatArray(levels.size)
    }

    private fun loop(g: Int) {
        val rate = 22050
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4096))
        } catch (e: Exception) { null }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) { rec?.release(); if (g == gen) { available = false; running = false }; return }
        val buf = ShortArray(rate / 50)  // 20 ms
        var floor = 0.0; var peak = 0.0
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
                val r = measure(rms, floor, peak, dt)
                floor = r[0]; peak = r[1]
                if (g == gen) levels = next(levels, r[2], dt)
            }
        } catch (e: Exception) {
        } finally {
            try { rec.stop() } catch (e: Exception) {}
            rec.release()
            if (g == gen) { available = false; levels = FloatArray(levels.size) }
        }
    }

    /**
     * Une mesure de plus : renvoie (bruit de fond, crête, force du son de 0 à 1). Le fond suit lentement les creux,
     * la crête retombe doucement.
     */
    fun measure(rms: Double, floor0: Double, peak0: Double, dt: Double): DoubleArray {
        val floor = if (rms < floor0 || floor0 == 0.0) rms else floor0 + (rms - floor0) * minOf(1.0, dt / 3.0)
        val peak = maxOf(rms, peak0 * Math.exp(-dt / 4.0), floor + 300.0)
        val x = ((rms - floor) / (peak - floor)).coerceIn(0.0, 1.0)
        return doubleArrayOf(floor, peak, x * x * (3 - 2 * x))  // courbe douce : le bruit reste sombre, les coups ressortent
    }

    /** Durée caractéristique de la retombée, en secondes : 0,06 (1) … 0,12 (3) … 1,4 (10). */
    private fun tau(fall: Int) = 0.06 * Math.pow(2.0, (fall - 1) / 2.0)
    /** Temps pour s'éteindre presque complètement après un coup, en secondes. */
    fun fallSeconds(fall: Int) = tau(fall) * 3

    /** Niveaux suivants pour un son de force [hit] : il monte tout de suite, puis redescend selon la retombée. Sous le seuil, il ne compte pas. */
    fun next(now: FloatArray, hit: Double, dt: Double): FloatArray {
        val out = FloatArray(now.size)
        for (gate in 0..MAX_GATE) {
            val min = gate / 10.0
            val target = ((hit - min) / (1 - min)).coerceIn(0.0, 1.0)
            for (fall in 1..MAX_FALL) {
                val i = slot(gate, fall); val was = now[i].toDouble()
                out[i] = (if (target > was) target else was + (target - was) * minOf(1.0, dt / tau(fall))).toFloat()
            }
        }
        return out
    }
}
