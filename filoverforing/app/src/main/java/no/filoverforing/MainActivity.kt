package no.filoverforing

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.random.Random

class MainActivity : Activity() {

    private lateinit var addressView: TextView
    private lateinit var statusView: TextView
    private lateinit var listView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Skjermen holdes på mens appen er åpen, så overføringen ikke stopper.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        startServerIfNeeded()
        setContentView(buildUi())
        handleShareIntent(intent)
        refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            server?.stop()
            server = null
        }
    }

    private fun startServerIfNeeded() {
        if (server == null) {
            val code = Random.nextInt(1000, 10000).toString()
            server = FileServer(applicationContext.contentResolver, code).also { it.start() }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(20))
            fitsSystemWindows = true
        }

        root.addView(TextView(this).apply {
            text = "Til Mac"
            textSize = 30f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.BLACK)
        })
        root.addView(TextView(this).apply {
            text = "1. Ha telefonen og Macen på samme Wi-Fi.\n" +
                "2. Velg filene du vil flytte.\n" +
                "3. Skriv adressen under i Safari på Macen."
            textSize = 16f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(8), 0, dp(16))
        })

        addressView = TextView(this).apply {
            textSize = 24f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.rgb(0, 80, 170))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(18), dp(12), dp(18))
            setTextIsSelectable(true)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.rgb(232, 240, 254))
            }
        }
        root.addView(addressView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        statusView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.GRAY)
            setPadding(0, dp(8), 0, dp(12))
        }
        root.addView(statusView)

        root.addView(button("Velg filer") { pickFiles() })
        root.addView(button("Velg en hel mappe") { pickFolder() })
        root.addView(button("Tøm lista", primary = false) {
            SharedFiles.clear()
            refresh()
        })

        listView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.BLACK)
            setPadding(0, dp(16), 0, 0)
        }
        root.addView(listView)

        return ScrollView(this).apply {
            setBackgroundColor(Color.WHITE)
            addView(root)
        }
    }

    private fun button(label: String, primary: Boolean = true, onClick: () -> Unit) =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 17f
            setTextColor(if (primary) Color.WHITE else Color.BLACK)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (primary) Color.rgb(0, 113, 227) else Color.rgb(232, 232, 237))
            }
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(54)).apply { topMargin = dp(10) }
            setOnClickListener { onClick() }
        }

    private fun refresh() {
        if (!::addressView.isInitialized) return
        val s = server
        val ip = FileServer.localIpAddress()
        if (s == null || ip == null) {
            addressView.text = "Ikke koblet til Wi-Fi"
            statusView.text = "Slå på Wi-Fi på telefonen og åpne appen på nytt."
        } else {
            val portPart = if (s.port == 80) "" else ":${s.port}"
            addressView.text = "http://$ip$portPart/${s.code}"
            statusView.text = "Hold appen åpen til Macen er ferdig med å laste ned."
        }
        val files = SharedFiles.all()
        listView.text = if (files.isEmpty()) {
            "Ingen filer valgt ennå. Du kan også trykke Del i Galleri eller Filer og velge «Til Mac»."
        } else {
            val total = files.sumOf { maxOf(it.size, 0L) }
            "Deler ${files.size} filer (${FileServer.formatSize(total)}):\n\n" +
                files.take(200).joinToString("\n") { "• ${it.path}" } +
                if (files.size > 200) "\n… og ${files.size - 200} til" else ""
        }
    }

    private fun pickFiles() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(intent, REQ_FILES)
    }

    private fun pickFolder() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER)
    }

    @Deprecated("Enkel løsning uten AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        statusView.text = "Leser filene …"
        Thread {
            when (requestCode) {
                REQ_FILES -> {
                    val uris = mutableListOf<Uri>()
                    data.clipData?.let { clip -> for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri) }
                    if (uris.isEmpty()) data.data?.let { uris.add(it) }
                    SharedFiles.addUris(this, uris)
                }
                REQ_FOLDER -> data.data?.let { SharedFiles.addTree(this, it) }
            }
            runOnUiThread { refresh() }
        }.start()
    }

    private fun handleShareIntent(intent: Intent?) {
        intent ?: return
        val uris = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> streamExtra(intent)?.let { uris.add(it) }
            Intent.ACTION_SEND_MULTIPLE -> streamListExtra(intent)?.let { uris.addAll(it) }
            else -> return
        }
        if (uris.isEmpty()) {
            intent.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) } }
        }
        SharedFiles.addUris(this, uris)
        // Hindrer at de samme filene legges til igjen hvis skjermen snus.
        intent.action = Intent.ACTION_MAIN
    }

    @Suppress("DEPRECATION")
    private fun streamExtra(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun streamListExtra(intent: Intent): List<Uri>? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)

    companion object {
        private const val REQ_FILES = 1
        private const val REQ_FOLDER = 2

        /** Serveren lever så lenge appen kjører, også når skjermen snus. */
        private var server: FileServer? = null
    }
}
