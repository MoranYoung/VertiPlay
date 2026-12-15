package dev.vertiplay.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import dev.vertiplay.R
import dev.vertiplay.databinding.ActivitySettingsBinding

/** Экран настроек: открывается значком-шестерёнкой в правом верхнем углу главной. */
class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().replace(R.id.settings_container, SettingsFragment()).commit()
        }
    }
}
