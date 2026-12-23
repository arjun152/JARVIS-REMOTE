package com.jarvis.remote

import android.app.Activity
import android.app.AlertDialog
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var cover: FrameLayout
    private var failed = false
    private var dialog: AlertDialog? = null
    private val prefs by lazy { getSharedPreferences("jarvis", MODE_PRIVATE) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView, url: String, icon: Bitmap?) {
                failed = false
                cover.animate().cancel()
                cover.alpha = 1f
                cover.visibility = View.VISIBLE
            }
            override fun onPageFinished(v: WebView, url: String) {
                if (!failed) cover.animate().alpha(0f).setStartDelay(250).setDuration(400)
                    .withEndAction { cover.visibility = View.GONE }
            }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (r.isForMainFrame) {
                    failed = true
                    askAddress()
                }
            }
        }
        cover = makeCover()
        val root = FrameLayout(this)
        root.addView(web)
        root.addView(cover)
        setContentView(root)
        val saved = prefs.getString("address", null)
        if (saved == null) askAddress() else open(saved)
    }

    private fun open(url: String) {
        useWifiFor(url)
        web.loadUrl(url)
    }

    // Android sends traffic over mobile data when the Wi-Fi has no internet, which cannot reach
    // the laptop. So for a home-network address, keep this app on Wi-Fi. Other addresses
    // (such as Tailscale) and a phone acting as the hotspot keep the normal route.
    private fun useWifiFor(url: String) {
        val home = Regex("^http://(192\\.168\\.|10\\.|172\\.(1[6-9]|2\\d|3[01])\\.)").containsMatchIn(url)
        val manager = getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val wifi = manager.allNetworks.firstOrNull {
            manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        manager.bindProcessToNetwork(if (home) wifi else null)
    }

    // Loading screen: the app mark, gently pulsing until the dashboard is ready.
    private fun makeCover(): FrameLayout {
        val size = (120 * resources.displayMetrics.density).toInt()
        val mark = ImageView(this)
        mark.setImageResource(R.drawable.ic_mark)
        mark.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(getColor(R.color.ink))
        }
        ObjectAnimator.ofPropertyValuesHolder(mark,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.92f, 1.06f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.92f, 1.06f)).apply {
            duration = 800
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
        return FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.bg))
            isClickable = true
            addView(mark, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        }
    }

    private fun askAddress() {
        if (dialog?.isShowing == true) return
        val box = EditText(this)
        box.hint = "192.168.1.5:8765"
        box.setText(prefs.getString("address", "")?.removePrefix("http://"))
        dialog = AlertDialog.Builder(this)
            .setTitle("Laptop address")
            .setMessage("Enter the address JARVIS shows. Keep the laptop on the same Wi-Fi.")
            .setView(box)
            .setPositiveButton("Connect") { _, _ ->
                val url = "http://" + box.text.toString().trim().removePrefix("http://")
                prefs.edit().putString("address", url).apply()
                open(url)
            }
            .setNeutralButton("Retry") { _, _ -> prefs.getString("address", null)?.let { open(it) } }
            .show()
    }

    // The back button opens the address box, so the laptop address can be changed.
    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        if (dialog?.isShowing == true) finish() else askAddress()
    }
}
