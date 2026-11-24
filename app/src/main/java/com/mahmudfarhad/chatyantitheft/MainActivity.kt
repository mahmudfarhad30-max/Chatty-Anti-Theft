package com.mahmudfarhad.chatyantitheft

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var dpm: DevicePolicyManager
    private lateinit var adminComponent: ComponentName
    private lateinit var statusText: TextView

    private val enableAdminLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            updateAdminStatus()
            if (result.resultCode == Activity.RESULT_OK) {
                statusText.text = "Chaty Anti-Theft\nStep 3: Device Admin Active (Ready to Lock)"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        adminComponent = ComponentName(this, AntiTheftDeviceAdminReceiver::class.java)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }

        statusText = TextView(this).apply {
            textSize = 20f
        }

        val toggleButton = Button(this).apply {
            text = "Enable / Manage Device Admin"
            setOnClickListener {
                if (dpm.isAdminActive(adminComponent)) {
                    dpm.removeActiveAdmin(adminComponent)
                    updateAdminStatus()
                } else {
                    val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                        putExtra(
                            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                            "Enable Device Admin to protect Chaty Anti-Theft."
                        )
                    }
                    enableAdminLauncher.launch(intent)
                }
            }
        }

        val lockNowButton = Button(this).apply {
            text = "Test Lock Screen Now"
            setOnClickListener {
                if (dpm.isAdminActive(adminComponent)) {
                    dpm.lockNow()
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "Please enable Device Admin first.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        layout.addView(statusText)
        layout.addView(toggleButton)
        layout.addView(lockNowButton)
        setContentView(layout)

        updateAdminStatus()
    }

    private fun updateAdminStatus() {
        val active = dpm.isAdminActive(adminComponent)
        statusText.text = if (active) {
            "Chaty Anti-Theft\nStep 3: Device Admin Active (Ready to Lock)"
        } else {
            "Chaty Anti-Theft\nStep 3: Device Admin Inactive"
        }
    }
}
