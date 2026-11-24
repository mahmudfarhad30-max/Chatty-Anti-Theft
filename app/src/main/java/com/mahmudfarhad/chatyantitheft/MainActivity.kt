package com.mahmudfarhad.chatyantitheft

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val textView = TextView(this).apply {
            text = "Chaty Anti-Theft\nStep 1: Base APK Ready"
            textSize = 20f
            setPadding(48, 96, 48, 48)
        }
        setContentView(textView)
    }
}
