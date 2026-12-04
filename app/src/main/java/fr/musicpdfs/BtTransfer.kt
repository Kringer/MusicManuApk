package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.zip.CRC32

/**
 * Transfert de la sauvegarde complète d'un appareil à l'autre, en Bluetooth, sans Internet.
 * Un appareil « reçoit » (il attend), l'autre « envoie » (il choisit le destinataire parmi les appareils associés).
 * Protocole : MAGIC, version, taille, octets du .zip, CRC32 ; le destinataire répond 1 (OK) ou 0 (erreur).
 */
object BtTransfer {
    private val SERVICE_UUID: UUID = UUID.fromString("6f1c2a7e-3b4d-4e59-9a1f-5d2c8b7e4a10")
    private const val MAGIC = 0x4D504446 // « MPDF »
    private const val VERSION = 1
    const val REQ_ENABLE = 41
    const val REQ_PERMISSION = 42

    private var pending: (() -> Unit)? = null

    private fun adapter(): BluetoothAdapter? = BluetoothAdapter.getDefaultAdapter()

    // ---------- préparation : Bluetooth présent, autorisé, allumé ----------

    private fun ready(a: Activity, action: () -> Unit) {
        val bt = adapter()
        if (bt == null) { info(a, "Cet appareil n'a pas de Bluetooth."); return }
        if (Build.VERSION.SDK_INT >= 31 && a.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
            pending = { ready(a, action) }
            a.requestPermissions(arrayOf("android.permission.BLUETOOTH_CONNECT"), REQ_PERMISSION)
            return
        }
        if (!bt.isEnabled) {
            pending = { ready(a, action) }
            a.startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE)
            return
        }
        action()
    }

    /** À appeler depuis onRequestPermissionsResult. */
    fun onPermission(a: Activity, granted: Boolean) {
        val p = pending; pending = null
        if (granted) p?.invoke()
        else info(a, "Sans l'autorisation « Appareils à proximité », le transfert Bluetooth est impossible.\n\nVous pouvez l'accorder dans Paramètres › Applications › MusicManu › Autorisations.")
    }

    /** À appeler depuis onActivityResult (demande d'activation du Bluetooth). */
    fun onEnable(a: Activity, ok: Boolean) {
        val p = pending; pending = null
        if (ok) p?.invoke() else info(a, "Le Bluetooth doit être activé pour le transfert.")
    }

    private fun info(a: Activity, msg: String) {
        AlertDialog.Builder(a).setMessage(msg).setPositiveButton("OK", null).show()
    }

    private fun openBtSettings(a: Activity) {
        try { a.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (e: Exception) {}
    }

    private fun keepScreenOn(a: Activity, on: Boolean) = a.runOnUiThread {
        if (on) a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun mo(bytes: Long) = String.format(Locale.FRANCE, "%.1f Mo", bytes / 1048576.0)

    private fun duration(sec: Long): String = when {
        sec < 60 -> "${sec} s"
        else -> "${sec / 60} min ${String.format(Locale.FRANCE, "%02d", sec % 60)} s"
    }

    /** Texte d'avancement : « 12,3 Mo sur 85,0 Mo — 180 Ko/s — reste environ 6 min 40 s ». */
    private fun status(done: Long, total: Long, startMs: Long): String {
        val el = (System.currentTimeMillis() - startMs).coerceAtLeast(1) / 1000.0
        val speed = done / el
        val left = if (speed > 0) ((total - done) / speed).toLong() else 0
        return "${mo(done)} sur ${mo(total)}\n${(speed / 1024).toInt()} Ko/s — reste environ ${duration(left)}"
    }

    // ---------- Recevoir ----------

    fun receive(a: Activity, onReceived: (Uri) -> Unit) = ready(a) { startReceive(a, onReceived) }

    private fun startReceive(a: Activity, onReceived: (Uri) -> Unit) {
        val bt = adapter() ?: return
        val server: BluetoothServerSocket = try {
            bt.listenUsingRfcommWithServiceRecord("MusicPdfs", SERVICE_UUID)
        } catch (e: Exception) { info(a, "Impossible d'attendre une connexion Bluetooth : ${e.message}"); return }
        @Suppress("DEPRECATION")
        val name = try { bt.name } catch (e: Exception) { null } ?: "cet appareil"
        var cancelled = false
        val dlg = ProgressDialog(a).apply {
            setTitle("Recevoir en Bluetooth")
            setMessage("En attente de l'autre appareil…\n\nSur l'autre appareil : ⚙ › Sauvegarde › « 📲 Envoyer », puis choisir « $name ».\n\n(Les deux appareils doivent être associés en Bluetooth.)")
            setCancelable(false)
            setButton(android.content.DialogInterface.BUTTON_NEGATIVE, "Annuler") { _, _ ->
                cancelled = true; try { server.close() } catch (e: Exception) {}
            }
            show()
        }
        keepScreenOn(a, true)
        Thread {
            val dest = File(a.cacheDir, "bt-recu.zip")
            var socket: BluetoothSocket? = null
            val result: String? = try {
                socket = server.accept()
                try { server.close() } catch (e: Exception) {}
                val input = DataInputStream(socket.inputStream.buffered(64 * 1024))
                val output = DataOutputStream(socket.outputStream)
                if (input.readInt() != MAGIC) throw java.io.IOException("l'autre appareil n'est pas MusicManu")
                val version = input.readInt()
                if (version != VERSION) throw java.io.IOException("versions de MusicManu différentes, mettez les deux appareils à jour")
                val total = input.readLong()
                val crc = CRC32()
                val start = System.currentTimeMillis()
                a.runOnUiThread {
                    dlg.setTitle("Réception en cours…")
                    dlg.setMessage("Ne fermez pas l'application.\n" + status(0, total, start))
                }
                var done = 0L
                var lastUi = 0L
                dest.delete()
                dest.outputStream().buffered(256 * 1024).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (done < total) {
                        val r = input.read(buf, 0, minOf(buf.size.toLong(), total - done).toInt())
                        if (r < 0) throw java.io.IOException("connexion coupée à ${mo(done)} sur ${mo(total)}")
                        out.write(buf, 0, r); crc.update(buf, 0, r); done += r
                        val now = System.currentTimeMillis()
                        if (now - lastUi > 500) { lastUi = now; val d = done; a.runOnUiThread { dlg.setMessage("Ne fermez pas l'application.\n" + status(d, total, start)) } }
                    }
                }
                val expectedCrc = input.readLong()
                val ok = dest.length() == total && crc.value == expectedCrc
                output.writeInt(if (ok) 1 else 0); output.flush()
                try { Thread.sleep(600) } catch (e: Exception) {}
                if (!ok) throw java.io.IOException("le fichier reçu est abîmé (contrôle CRC incorrect), recommencez")
                null
            } catch (e: Throwable) {
                if (cancelled) "" else (e.message ?: e.javaClass.simpleName)
            } finally {
                try { socket?.close() } catch (e: Exception) {}
                try { server.close() } catch (e: Exception) {}
                keepScreenOn(a, false)
            }
            a.runOnUiThread {
                try { dlg.dismiss() } catch (e: Exception) {}
                when {
                    result == null -> onReceived(Uri.fromFile(dest)) // suite : choix « Tout remplacer / Fusionner » + vérification
                    result.isEmpty() -> {}
                    else -> info(a, "❌ Réception interrompue : $result")
                }
            }
        }.start()
    }

    // ---------- Envoyer ----------

    fun send(a: Activity) = Backup.chooseParts(a, "Envoyer en Bluetooth : quoi ?") { parts -> ready(a) { chooseDevice(a, parts) } }

    private fun chooseDevice(a: Activity, parts: Set<String>) {
        val bt = adapter() ?: return
        val devices: List<BluetoothDevice> = try { bt.bondedDevices?.toList() ?: emptyList() } catch (e: SecurityException) { emptyList() }
        if (devices.isEmpty()) {
            AlertDialog.Builder(a).setTitle("Envoyer en Bluetooth")
                .setMessage("Aucun appareil associé.\n\nAssociez d'abord les deux appareils dans les paramètres Bluetooth d'Android (une seule fois), puis revenez ici.")
                .setPositiveButton("Paramètres Bluetooth") { _, _ -> openBtSettings(a) }
                .setNegativeButton("Annuler", null).show()
            return
        }
        val names = devices.map { d -> (try { d.name } catch (e: Exception) { null }) ?: d.address }
        AlertDialog.Builder(a).setTitle("Envoyer à quel appareil ?")
            .setItems(names.toTypedArray()) { _, i -> startSend(a, devices[i], names[i], parts) }
            .setNeutralButton("Associer un autre appareil…") { _, _ -> openBtSettings(a) }
            .setNegativeButton("Annuler", null).show()
    }

    private fun startSend(a: Activity, device: BluetoothDevice, name: String, parts: Set<String>) {
        var cancelled = false
        var socket: BluetoothSocket? = null
        val dlg = ProgressDialog(a).apply {
            setTitle("Envoyer à « $name »")
            setMessage("Préparation de la sauvegarde…")
            setCancelable(false)
            setButton(android.content.DialogInterface.BUTTON_NEGATIVE, "Annuler") { _, _ ->
                cancelled = true; try { socket?.close() } catch (e: Exception) {}
            }
            show()
        }
        keepScreenOn(a, true)
        Thread {
            val tmp = File(a.cacheDir, "bt-envoi.zip")
            val result: String? = try {
                Backup.buildFile(a, tmp, parts) { d, t -> a.runOnUiThread { dlg.setMessage("Préparation de la sauvegarde… $d / $t") } }
                if (cancelled) throw InterruptedException()
                val total = tmp.length()
                a.runOnUiThread { dlg.setMessage("Connexion à « $name »…\n\nSur « $name » : ⚙ › Sauvegarde › « 📶 Recevoir » doit être en attente.") }
                try { adapter()?.cancelDiscovery() } catch (e: Exception) {}
                val s = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
                socket = s
                try { s.connect() } catch (e: Exception) {
                    throw java.io.IOException("« $name » ne répond pas. Vérifiez que « 📶 Recevoir » est lancé dessus et que les appareils sont proches.")
                }
                val out = DataOutputStream(s.outputStream.buffered(64 * 1024))
                val input = DataInputStream(s.inputStream)
                out.writeInt(MAGIC); out.writeInt(VERSION); out.writeLong(total)
                val crc = CRC32()
                val start = System.currentTimeMillis()
                var done = 0L
                var lastUi = 0L
                tmp.inputStream().use { fin ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = fin.read(buf); if (r < 0) break
                        out.write(buf, 0, r); crc.update(buf, 0, r); done += r
                        val now = System.currentTimeMillis()
                        if (now - lastUi > 500) { lastUi = now; val d = done; a.runOnUiThread { dlg.setMessage("Envoi en cours, ne fermez pas l'application.\n" + status(d, total, start)) } }
                    }
                }
                out.writeLong(crc.value); out.flush()
                a.runOnUiThread { dlg.setMessage("Vérification par l'autre appareil…") }
                val ack = input.readInt()
                if (ack != 1) throw java.io.IOException("l'autre appareil a reçu un fichier abîmé, recommencez")
                val secs = (System.currentTimeMillis() - start) / 1000
                "✅ " + (if (parts == Backup.ALL) "Sauvegarde complète" else parts.joinToString(", ") { Backup.partLabel(it) }) + " envoyé(e) à « $name » (${mo(total)} en ${duration(secs)}).\n\nSur « $name », confirmez l'import."
            } catch (e: Throwable) {
                if (cancelled) null else "❌ Envoi interrompu : ${e.message ?: e.javaClass.simpleName}"
            } finally {
                try { socket?.close() } catch (e: Exception) {}
                tmp.delete()
                keepScreenOn(a, false)
            }
            a.runOnUiThread {
                try { dlg.dismiss() } catch (e: Exception) {}
                if (result != null) info(a, result)
            }
        }.start()
    }
}
