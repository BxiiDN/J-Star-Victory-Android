package id.jstars.port.core

import android.content.Context
import java.io.File

/** Everything the app writes lives in its private storage: the player's game folder is only read. */
class AppPaths(ctx: Context) {
    val files: File = ctx.filesDir
    val shadow = File(files, "shadow")                 // mirror of the game folder: directories + sparse files
    val scanDir = File(files, "scan")
    val inventory = File(scanDir, "inventory.tsv")
    val scanJson = File(scanDir, "last_scan.json")
    val modules = File(files, "modules")               // imported game modules: <TITLE_ID>/
    val drivers = File(files, "drivers")               // imported driver packages: <name>/
    val driverResults = File(drivers, "results.json")
    val trialMarker = File(drivers, "trial.state")     // "<driver id>" while a driver is on trial; "ok" once a frame showed
    val profiles = File(files, "profiles")              // save profiles: <name>/dev_hdd0/home/00000001/savedata/
    val backups = File(files, "backups")
    val cache = File(ctx.cacheDir.parentFile, "shadercache").also { it.mkdirs() }
    val logs = File(files, "logs")
    val portArt = File(files, "port_art")              // menu_font.jmf, labels, EX logo (our own art, from the APK assets)
    val controls = File(files, "controls")
    val settingsFile = File(files, "play_settings.txt") // jsp-vs-ex's settings file (JSP_SETTINGS_FILE)
    val tmp = File(ctx.codeCacheDir, "adrenotools").also { it.mkdirs() }
    val hookDir: String = ctx.applicationInfo.nativeLibraryDir

    fun profileDir(name: String) = File(profiles, Util.safeName(name))
    fun savedata(profile: String) = File(profileDir(profile), "dev_hdd0/home/00000001/savedata")
    fun module(titleId: String) = File(modules, Util.safeName(titleId))

    init { listOf(shadow, scanDir, modules, drivers, profiles, backups, logs, portArt, controls).forEach { it.mkdirs() } }
}
