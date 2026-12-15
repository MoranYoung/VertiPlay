package dev.vertiplay.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import dev.vertiplay.BuildConfig
import dev.vertiplay.R
import dev.vertiplay.databinding.ActivityAboutBinding

class AboutActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val b = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.tvVersion.text = getString(R.string.version_fmt, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
    }
}
