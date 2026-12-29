package com.fluxsend

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/** Um app recebido: um APK ou o conjunto de APKs de um app dividido. */
class AppPackage(val label: String, val uris: List<Uri>)

object ReceivedApps {
    private fun prefs(c: Context) = c.getSharedPreferences("apps", 0)

    fun list(c: Context): List<AppPackage> = runCatching {
        val a = JSONArray(prefs(c).getString("list", "[]"))
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            val u = o.getJSONArray("u")
            AppPackage(o.getString("n"), List(u.length()) { Uri.parse(u.getString(it)) })
        }
    }.getOrDefault(emptyList())

    fun add(c: Context, apps: List<AppPackage>) {
        if (apps.isEmpty()) return
        val a = JSONArray()
        (apps + list(c).filter { old -> apps.none { it.label == old.label } }).take(30).forEach {
            a.put(JSONObject().put("n", it.label).put("u", JSONArray(it.uris.map(Uri::toString))))
        }
        prefs(c).edit().putString("list", a.toString()).apply()
    }
}

private fun say(c: Context, text: String) =
    Handler(Looper.getMainLooper()).post { Toast.makeText(c, text, Toast.LENGTH_LONG).show() }

fun install(context: Context, app: AppPackage) {
    val c = context.applicationContext
    if (!c.packageManager.canRequestPackageInstalls()) {
        say(c, "Permita a instalação pelo FluxSend e toque em Instalar de novo")
        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")))
        return
    }
    say(c, "Preparando ${app.label}…")
    Thread {
        val installer = c.packageManager.packageInstaller
        var id = -1
        try {
            id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
            installer.openSession(id).use { session ->
                app.uris.forEachIndexed { i, uri ->
                    (c.contentResolver.openInputStream(uri) ?: error("Arquivo apagado")).use { source ->
                        session.openWrite("$i.apk", 0, -1).use { target ->
                            source.copyTo(target, 256 * 1024)
                            session.fsync(target)
                        }
                    }
                }
                val result = PendingIntent.getBroadcast(c, id, Intent(c, InstallReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(result.intentSender)
            }
        } catch (e: Exception) {
            if (id >= 0) runCatching { installer.abandonSession(id) }
            say(c, "Não foi possível instalar: ${e.message}")
        }
    }.start()
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> say(context, "App instalado")
            PackageInstaller.STATUS_FAILURE_ABORTED -> say(context, "Instalação cancelada")
            else -> say(context, "Falha na instalação: " +
                intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty())
        }
    }
}
