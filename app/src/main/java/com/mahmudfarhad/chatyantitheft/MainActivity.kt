package com.mahmudfarhad.chatyantitheft

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener

class MainActivity : AppCompatActivity() {

    private lateinit var dpm: DevicePolicyManager
    private lateinit var adminComponent: ComponentName
    private lateinit var statusText: TextView
    private lateinit var locationText: TextView

    private lateinit var auth: FirebaseAuth
    private var userRef: DatabaseReference? = null
    private var commandsListener: ValueEventListener? = null

    private var ringtone: Ringtone? = null
    private var isAlarmPlaying = false
    private var lastLat: Double? = null
    private var lastLng: Double? = null

    private val prefs by lazy {
        getSharedPreferences("chaty_antitheft_prefs", Context.MODE_PRIVATE)
    }

    private val enableAdminLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            updateAdminStatus()
            if (result.resultCode == Activity.RESULT_OK) {
                statusText.text = "Chaty Anti-Theft\nStep 3: Device Admin Active (Ready to Lock)"
            }
        }

    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            if (granted) {
                fetchAndSaveLocation(openMapAfter = false)
            } else {
                Toast.makeText(this, "লোকেশন পারমিশন প্রয়োজন", Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()
        val currentUser = auth.currentUser
        if (currentUser == null) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        adminComponent = ComponentName(this, AntiTheftDeviceAdminReceiver::class.java)

        val scrollView = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        statusText = TextView(this).apply {
            textSize = 18f
            setPadding(0, 0, 0, 24)
        }

        locationText = TextView(this).apply {
            text = "লোকেশন: এখনো আপডেট হয়নি"
            textSize = 15f
            setPadding(0, 16, 0, 24)
        }

        val toggleButton = Button(this).apply {
            text = "ENABLE / MANAGE DEVICE ADMIN"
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
            text = "TEST LOCK SCREEN NOW"
            setOnClickListener {
                lockDeviceNow()
            }
        }

        val testAlarmButton = Button(this).apply {
            text = "TEST ALARM NOW"
            setOnClickListener {
                startAlarm()
                userRef?.child("commands")?.child("alarm")?.setValue(true)
            }
        }

        val stopAlarmButton = Button(this).apply {
            text = "STOP ALARM (PASSWORD REQUIRED)"
            setOnClickListener {
                if (!isAlarmPlaying) {
                    Toast.makeText(this@MainActivity, "অ্যালার্ম বাজছে না", Toast.LENGTH_SHORT).show()
                } else {
                    showStopAlarmPasswordDialog()
                }
            }
        }

        val setPasswordButton = Button(this).apply {
            text = "SET / CHANGE ALARM PASSWORD"
            setOnClickListener {
                showChangePasswordDialog()
            }
        }

        val updateLocationButton = Button(this).apply {
            text = "GET CURRENT LOCATION"
            setOnClickListener {
                ensureLocationPermissionAndFetch(openMapAfter = false)
            }
        }

        val openMapButton = Button(this).apply {
            text = "OPEN LOCATION IN MAP"
            setOnClickListener {
                if (lastLat != null && lastLng != null) {
                    openInGoogleMaps(lastLat!!, lastLng!!)
                } else {
                    ensureLocationPermissionAndFetch(openMapAfter = true)
                }
            }
        }

        val logoutButton = Button(this).apply {
            text = "LOG OUT"
            setOnClickListener {
                stopAlarmForceInternal()
                auth.signOut()
                startActivity(Intent(this@MainActivity, LoginActivity::class.java))
                finish()
            }
        }

        layout.addView(statusText)
        layout.addView(toggleButton)
        layout.addView(lockNowButton)
        layout.addView(testAlarmButton)
        layout.addView(stopAlarmButton)
        layout.addView(setPasswordButton)
        layout.addView(locationText)
        layout.addView(updateLocationButton)
        layout.addView(openMapButton)
        layout.addView(logoutButton)

        scrollView.addView(layout)
        setContentView(scrollView)

        updateAdminStatus()
        setupFirebaseForUser(currentUser.uid, currentUser.email ?: "")
    }

    private fun setupFirebaseForUser(uid: String, email: String) {
        val db = FirebaseDatabase.getInstance()
        val ref = db.getReference("users").child(uid)
        userRef = ref

        val deviceMap = mapOf(
            "email" to email,
            "model" to Build.MODEL,
            "lastSeen" to System.currentTimeMillis()
        )
        ref.child("device").updateChildren(deviceMap)

        ref.child("commands").addListenerForSingleValueEvent(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) {
                    ref.child("commands").setValue(
                        mapOf(
                            "lock" to false,
                            "alarm" to false,
                            "locate" to false
                        )
                    )
                }
            }

            override fun onCancelled(error: DatabaseError) {}
        })

        commandsListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val shouldLock = snapshot.child("lock").getValue(Boolean::class.java) == true
                val shouldAlarm = snapshot.child("alarm").getValue(Boolean::class.java) == true
                val shouldLocate = snapshot.child("locate").getValue(Boolean::class.java) == true

                if (shouldLock) {
                    ref.child("commands").child("lock").setValue(false)
                    lockDeviceNow()
                }

                if (shouldAlarm) {
                    startAlarm()
                } else if (isAlarmPlaying) {
                    // ডাটাবেজে alarm false থাকলেও পাসওয়ার্ড ছাড়া বন্ধ হবে না; বরং alarm আবার true করে সুরক্ষিত রাখা হবে
                    Toast.makeText(
                        this@MainActivity,
                        "অ্যালার্ম বন্ধ করতে পাসওয়ার্ড দিন!",
                        Toast.LENGTH_SHORT
                    ).show()
                    ref.child("commands").child("alarm").setValue(true)
                }

                if (shouldLocate) {
                    ref.child("commands").child("locate").setValue(false)
                    ensureLocationPermissionAndFetch(openMapAfter = false)
                }
            }

            override fun onCancelled(error: DatabaseError) {}
        }

        ref.child("commands").addValueEventListener(commandsListener!!)
    }

    private fun lockDeviceNow() {
        if (dpm.isAdminActive(adminComponent)) {
            dpm.lockNow()
        } else {
            Toast.makeText(this, "Please enable Device Admin first.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startAlarm() {
        if (isAlarmPlaying) return
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0)

            val alarmUri: Uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

            ringtone = RingtoneManager.getRingtone(applicationContext, alarmUri)?.apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    isLooping = true
                }
                play()
            }
            isAlarmPlaying = true
            Toast.makeText(this, "অ্যালার্ম শুরু হয়েছে! বন্ধ করতে পাসওয়ার্ড দিন।", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "অ্যালার্ম চালু করা যায়নি: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showStopAlarmPasswordDialog() {
        val savedPassword = prefs.getString("alarm_password", "1234") ?: "1234"
        val input = EditText(this).apply {
            hint = "অ্যালার্ম বন্ধ করার পাসওয়ার্ড লিখুন"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        AlertDialog.Builder(this)
            .setTitle("অ্যালার্ম বন্ধ করতে পাসওয়ার্ড দিন")
            .setMessage("সঠিক পাসওয়ার্ড না দিলে অ্যালার্ম বন্ধ হবে না।")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("বন্ধ করুন") { _, _ ->
                val entered = input.text.toString().trim()
                if (entered == savedPassword) {
                    stopAlarmForceInternal()
                    userRef?.child("commands")?.child("alarm")?.setValue(false)
                    Toast.makeText(this, "সঠিক পাসওয়ার্ড! অ্যালার্ম বন্ধ হয়েছে।", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        this,
                        "ভুল পাসওয়ার্ড! অ্যালার্ম বন্ধ হয়নি।",
                        Toast.LENGTH_SHORT
                    ).show()
                    if (!isAlarmPlaying) {
                        startAlarm()
                    }
                    showStopAlarmPasswordDialog()
                }
            }
            .setNegativeButton("বাতিল") { dialog, _ ->
                dialog.dismiss()
                Toast.makeText(this, "অ্যালার্ম চালু রয়েছে", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showChangePasswordDialog() {
        val currentSaved = prefs.getString("alarm_password", "1234") ?: "1234"
        val input = EditText(this).apply {
            hint = "নতুন পাসওয়ার্ড দিন (বর্তমান: $currentSaved)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        AlertDialog.Builder(this)
            .setTitle("অ্যালার্ম পাসওয়ার্ড সেট করুন")
            .setView(input)
            .setPositiveButton("সেভ করুন") { _, _ ->
                val newPass = input.text.toString().trim()
                if (newPass.length < 4) {
                    Toast.makeText(this, "কমপক্ষে ৪ অক্ষরের পাসওয়ার্ড দিন", Toast.LENGTH_SHORT).show()
                } else {
                    prefs.edit().putString("alarm_password", newPass).apply()
                    Toast.makeText(this, "নতুন অ্যালার্ম পাসওয়ার্ড সেভ হয়েছে", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun stopAlarmForceInternal() {
        try {
            ringtone?.stop()
        } catch (_: Exception) {
        }
        ringtone = null
        isAlarmPlaying = false
    }

    private fun ensureLocationPermissionAndFetch(openMapAfter: Boolean) {
        val fineGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (fineGranted || coarseGranted) {
            fetchAndSaveLocation(openMapAfter)
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    private fun fetchAndSaveLocation(openMapAfter: Boolean) {
        val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED &&
            ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val gpsLoc: Location? = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        val netLoc: Location? = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        val bestLoc: Location? = gpsLoc ?: netLoc

        if (bestLoc != null) {
            val lat = bestLoc.latitude
            val lng = bestLoc.longitude
            lastLat = lat
            lastLng = lng

            val mapUrl = "https://maps.google.com/?q=$lat,$lng"
            locationText.text = "লোকেশন:\nLat: $lat\nLng: $lng"

            userRef?.child("location")?.setValue(
                mapOf(
                    "latitude" to lat,
                    "longitude" to lng,
                    "mapLink" to mapUrl,
                    "updatedAt" to System.currentTimeMillis()
                )
            )

            Toast.makeText(this, "লোকেশন আপডেট হয়েছে", Toast.LENGTH_SHORT).show()
            if (openMapAfter) {
                openInGoogleMaps(lat, lng)
            }
        } else {
            Toast.makeText(
                this,
                "লোকেশন পাওয়া যায়নি—ফোনের Location/GPS চালু করে আবার চেষ্টা করুন",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun openInGoogleMaps(lat: Double, lng: Double) {
        val uri = Uri.parse("geo:$lat,$lng?q=$lat,$lng(Chaty+Device)")
        val mapIntent = Intent(Intent.ACTION_VIEW, uri)
        try {
            startActivity(mapIntent)
        } catch (_: Exception) {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=$lat,$lng"))
            startActivity(webIntent)
        }
    }

    private fun updateAdminStatus() {
        val active = dpm.isAdminActive(adminComponent)
        statusText.text = if (active) {
            "Chaty Anti-Theft\nStep 3: Device Admin Active (Ready to Lock)"
        } else {
            "Chaty Anti-Theft\nStep 3: Device Admin Inactive"
        }
    }

    override fun onDestroy() {
        commandsListener?.let { listener ->
            userRef?.child("commands")?.removeEventListener(listener)
        }
        stopAlarmForceInternal()
        super.onDestroy()
    }
}
