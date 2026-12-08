package id.jstars.port.probe

import android.app.Activity
import android.os.Bundle
import android.os.Process
import android.widget.TextView
import id.jstars.port.nativebridge.JsxNative
import java.io.File

/**
 * Runs one driver check or benchmark in the ":probe" process and writes the JSON result to the file named in the
 * intent. A driver that crashes kills only this process: the launcher sees no result file and records the failure.
 */
class ProbeActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val mode = intent.getStringExtra("mode") ?: "probe"
        val out = File(intent.getStringExtra("out")!!)
        setContentView(TextView(this).apply {
            text = if (mode == "bench") "Benchmark driver berjalan…\n(scene uji 1280×720, bukan data game)" else "Uji inisialisasi Vulkan…"
            setPadding(48, 48, 48, 48); textSize = 16f
        })
        setFinishOnTouchOutside(false)
        val dir = intent.getStringExtra("driver_dir") ?: ""
        val name = intent.getStringExtra("driver_name") ?: ""
        val tmp = File(codeCacheDir, "adrenotools-probe").apply { deleteRecursively(); mkdirs() }.path
        Thread {
            File(out.path + ".started").writeText("1")
            val r = if (mode == "bench") JsxNative.nativeBenchmark(dir, name, applicationInfo.nativeLibraryDir, tmp,
                        intent.getIntExtra("frames", 300), intent.getIntExtra("iters", 48))
                    else JsxNative.nativeVkProbe(dir, name, applicationInfo.nativeLibraryDir, tmp)
            out.writeText(r)
            runOnUiThread {
                setResult(RESULT_OK)
                finish()
                // the driver stays loaded in this process: end it so the next check starts clean
                window.decorView.postDelayed({ Process.killProcess(Process.myPid()) }, 200)
            }
        }.start()
    }
}
