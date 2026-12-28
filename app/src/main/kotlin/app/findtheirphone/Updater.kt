package app.findtheirphone

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A newer version, already downloaded and checked. */
class Update(val build: Int, val notes: String, val file: File)

/**
 * Finds, downloads and installs new versions from this repo's GitHub releases.
 * From Android 12 an app may replace itself without asking. Older versions ask each time.
 */
object Updater {
    /** Changed by tests. */
    var url = "https://github.com/undeadvampiresnail/FindTheirPhone/releases/latest/download"

    val canBeSilent = Build.VERSION.SDK_INT >= 31

    fun allowed(c: Context) = c.packageManager.canRequestPackageInstalls()

    /** Null when this is the newest version. Waits for the network, so keep it off the main thread. */
    fun download(c: Context, current: Int = BuildConfig.VERSION_CODE): Update? {
        val latest = JSONObject(get("latest.json") { it.readBytes().decodeToString() })
        val build = latest.getInt("build")
        val folder = File(c.cacheDir, "update").apply { mkdirs() }
        val file = File(folder, "$build.apk")
        folder.listFiles()?.filter { it != file }?.forEach { it.delete() }
        if (build <= current) {
            file.delete()
            return null
        }
        val wanted = latest.getString("sha256")
        if (!file.exists() || sha256(file) != wanted) {
            get("FindPartnersPhone.apk") { from -> file.outputStream().use { from.copyTo(it) } }
            if (sha256(file) != wanted) {
                file.delete()
                throw java.io.IOException("The download came through damaged.")
            }
        }
        return Update(build, latest.optString("notes"), file)
    }

    /**
     * Opens Android's installer the way a browser does. On a Galaxy S9 with Android 10,
     * [install] stopped without a word after the PIN, and this way worked.
     */
    fun openInstaller(activity: Activity, update: Update) {
        val file = FileProvider.getUriForFile(activity, "${activity.packageName}.update", update.file)
        activity.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(file, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }

    /** Android closes the app to replace it. */
    fun install(c: Context, update: Update) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(c.packageName)
        if (canBeSilent) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("app", 0, update.file.length()).use { to ->
                update.file.inputStream().use { it.copyTo(to) }
                session.fsync(to)
            }
            // Mutable, because Android adds the result to it.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (canBeSilent) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(c, 3, Intent(c, UpdateResult::class.java), flags).intentSender)
        }
    }

    /** Why Android refused the last update of this version, or null. */
    fun problem(c: Context): String? =
        settings(c).getString("update_problem", null)?.takeIf { settings(c).getInt("update_problem_in", 0) == BuildConfig.VERSION_CODE }

    fun setProblem(c: Context, why: String?) {
        settings(c).edit().putString("update_problem", why).putInt("update_problem_in", BuildConfig.VERSION_CODE).apply()
    }

    private fun settings(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun <T> get(name: String, read: (java.io.InputStream) -> T): T {
        val connection = URL("$url/$name").openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 30_000
        try {
            return connection.inputStream.use(read)
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { from ->
            val buffer = ByteArray(65_536)
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Shows Android's own "update this app?" question when it wants one, and keeps the reason if it refuses. */
class UpdateResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (status == PackageInstaller.STATUS_SUCCESS) return
            val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            Updater.setProblem(context, "${why ?: "no reason given"} (code $status)")
            MainActivity.onScreen?.showUpdateProblem()
            return
        }
        @Suppress("DEPRECATION")
        val question = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
        val screen = MainActivity.onScreen
        if (screen != null) {
            screen.startActivity(question)
        } else {
            // Android wouldn't show it now. Ask the next time the app is open.
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("ask_to_update", true).apply()
        }
    }
}
