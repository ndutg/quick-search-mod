package com.tk.quicksearch.mod

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** mod: settings screen for live wallpaper capture (Patch 13). */
class ModLiveCaptureActivity : Activity() {
    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val context = this
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val gap = (14 * density).toInt()
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        fun add(view: View) {
            column.addView(
                view,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = gap },
            )
        }
        add(TextView(context).apply { text = "Live wallpaper capture"; textSize = 22f })
        add(TextView(context).apply {
            text = "When a live wallpaper is active, Quick Search takes one screenshot of your home screen per wallpaper " +
                "and uses it as the background for Home and the overlay. Static wallpapers are not affected. " +
                "Needs the Quick Search accessibility service. Off means the app behaves as before."
        })
        add(Switch(context).apply {
            text = "Use captured live wallpaper"
            isChecked = ModLiveWallpaperCapture.isEnabled(context)
            setOnCheckedChangeListener { _, checked ->
                ModLiveWallpaperCapture.setEnabled(context, checked)
                render()
            }
        })
        add(TextView(context).apply { text = ModLiveWallpaperCapture.statusText(context) })
        add(Button(context).apply {
            text = "Recapture now"
            isEnabled = ModLiveWallpaperCapture.isEnabled(context)
            setOnClickListener {
                ModLiveWallpaperCapture.requestRecapture(context)
                Toast.makeText(context, "Now go to your home screen and wait a second", Toast.LENGTH_LONG).show()
                render()
            }
        })
        add(Button(context).apply {
            text = "Open accessibility settings"
            setOnClickListener {
                runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }
        })
        setContentView(ScrollView(context).apply { addView(column) })
    }
}
