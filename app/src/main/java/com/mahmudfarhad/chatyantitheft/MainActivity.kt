package com.mahmudfarhad.chatyantitheft

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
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
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.pow

class MainActivity : AppCompatActivity() {

    private lateinit var dpm: DevicePolicyManager
    private lateinit var adminComponent: ComponentName
    private lateinit var statusText: TextView
    private lateinit var locationText: TextView

    private lateinit var auth: FirebaseAuth
    private var userRef: DatabaseReference? = null
    private val dbUrl = "https://my-chat-app-d09ca-default-rtdb.asia-southeast1.firebasedatabase.app"
    private var commandsListener: ValueEventListener? = null

    private var ringtone: Ringtone? = null
    private var isAlarmPlaying = false
    private var lastLat: Double? = null
    private var lastLng: Double? = null

    private val btUuid: UUID = UUID.fromString("7f3a9c21-6b84-4d52-9e17-2a8c5f0b31d6")
    private var serverSocket: BluetoothServerSocket? = null
    private var listeningBluetooth = false
    private var scanReceiverRegistered = false
    private val discoveredChattyDevices = mutableListOf<BluetoothDevice>()
    private val scannedBluetoothDevices = mutableMapOf<String, BluetoothDevice>()
    private val deviceRssiMap = mutableMapOf<String, Int>()
    private val remoteSessionDurationMs = 10 * 60 * 1000L
    private var savedRemoteEmail: String? = null
    private var savedRemoteUid: String? = null
    private var remoteSessionExpiryMs: Long = 0L

    private fun hasActiveRemoteSession(): Boolean {
        return !savedRemoteEmail.isNullOrBlank() &&
            !savedRemoteUid.isNullOrBlank() &&
            System.currentTimeMillis() < remoteSessionExpiryMs
    }

    private fun onRemotePanelClosed() {
        clearRemoteSession()
    }

    private fun saveRemoteSession(email: String, uid: String) {
        savedRemoteEmail = email.trim()
        savedRemoteUid = uid
        remoteSessionExpiryMs = System.currentTimeMillis() + remoteSessionDurationMs
    }

    private fun clearRemoteSession() {
        savedRemoteEmail = null
        savedRemoteUid = null
        remoteSessionExpiryMs = 0L
    }

    private fun sendRemoteCommandToTarget(targetUid: String, commandKey: String, statusMessage: String) {
        val cmdRef = FirebaseDatabase.getInstance(dbUrl)
            .getReference("users")
            .child(targetUid)
            .child("commands")
            .child(commandKey)

        cmdRef.setValue(true)
            .addOnSuccessListener {
                Toast.makeText(this, statusMessage, Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener {
                Toast.makeText(this, "Failed to send command", Toast.LENGTH_SHORT).show()
            }
    }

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
                Toast.makeText(this, "Location permission required", Toast.LENGTH_SHORT).show()
            }
        }

    
private val initialPermissionsLauncher = registerForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions()
) { permissions ->

    val locationGranted =
        permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
        permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true

    val notificationGranted =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        permissions[Manifest.permission.POST_NOTIFICATIONS] == true

    if (locationGranted) {
        fetchAndSaveLocation(openMapAfter = false)
    } else {
        Toast.makeText(this, "Location permission denied.", Toast.LENGTH_SHORT).show()
    }

    if (notificationGranted) {
        startBackgroundProtectionService()
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val btConnect = ContextCompat.checkSelfPermission(
            this, Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED

        val btScan = ContextCompat.checkSelfPermission(
            this, Manifest.permission.BLUETOOTH_SCAN
        ) == PackageManager.PERMISSION_GRANTED

        val btAdvertise = ContextCompat.checkSelfPermission(
            this, Manifest.permission.BLUETOOTH_ADVERTISE
        ) == PackageManager.PERMISSION_GRANTED

        if (btConnect && btScan && btAdvertise) {
            startBluetoothAlarmServer()
            requestBluetoothDiscoverable()
        } else {
            Toast.makeText(
                this,
                "Bluetooth permissions are required.",
                Toast.LENGTH_LONG
            ).show()
        }
    } else {
        startBluetoothAlarmServer()
        requestBluetoothDiscoverable()
    }
}
 
private fun requestRequiredPermissionsOnStart() {
    val neededPermissions = mutableListOf<String>()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val btPermissions = arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE
        )

        for (permission in btPermissions) {
            if (ContextCompat.checkSelfPermission(
                    this, permission
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                neededPermissions.add(permission)
            }
        }
    }

    if (ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) != PackageManager.PERMISSION_GRANTED
    ) {
        neededPermissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) != PackageManager.PERMISSION_GRANTED
    ) {
        neededPermissions.add(Manifest.permission.POST_NOTIFICATIONS)
    }

    if (neededPermissions.isNotEmpty()) {
        initialPermissionsLauncher.launch(
            neededPermissions.toTypedArray()
        )
    } else {
        startBackgroundProtectionService()
        startBluetoothAlarmServer()
        requestBluetoothDiscoverable()
    }
}


    private fun startBackgroundProtectionService() {
        if (FirebaseAuth.getInstance().currentUser == null) return
        val intent = Intent(this, RemoteCommandService::class.java)
        ContextCompat.startForegroundService(this, intent)
    }

    private val bluetoothPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
            showBluetoothPanel()
            startBluetoothAlarmServer()
        }

        private val enableBluetoothLauncher =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            if (adapter != null) {
                startBluetoothSignalScan(adapter)
            }
        } else {
            Toast.makeText(this, "Bluetooth is required to scan devices", Toast.LENGTH_SHORT).show()
        }
    }
    private val btScanReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {

if (intent?.action == BluetoothDevice.ACTION_UUID) {

    val device: BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(
                BluetoothDevice.EXTRA_DEVICE,
                BluetoothDevice::class.java
            )
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    val uuids = intent.getParcelableArrayExtra(
        BluetoothDevice.EXTRA_UUID
    )

    if (device != null) {

        val uuidText = uuids?.joinToString {
            it.toString()
        } ?: "NO UUID RETURNED"

        android.util.Log.d(
            "CHATTY_UUID",
            "Device: ${device.name}, UUIDs: $uuidText"
        )

        val foundChatty = uuids?.any {
            it.toString().equals(
                btUuid.toString(),
                ignoreCase = true
            )
        } == true

        if (foundChatty) {
            if (discoveredChattyDevices.none {
                    it.address == device.address
                }) {
                discoveredChattyDevices.add(device)
            }

            runOnUiThread {
                Toast.makeText(
                    this@MainActivity,
                    "Chatty UUID matched!",
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            runOnUiThread {
                Toast.makeText(
                this@MainActivity,
                "UUIDs: $uuidText",
                Toast.LENGTH_LONG
               ).show()

            }
        }
    }
}

        
if (intent?.action == BluetoothDevice.ACTION_FOUND) {

    val device: BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(
                BluetoothDevice.EXTRA_DEVICE,
                BluetoothDevice::class.java
            )
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    val rssi = intent.getShortExtra(
        BluetoothDevice.EXTRA_RSSI,
        Short.MIN_VALUE
    ).toInt()

    if (device != null) {
        scannedBluetoothDevices[device.address] = device

        if (rssi != Short.MIN_VALUE.toInt()) {
            deviceRssiMap[device.address] = rssi
        }
    }
}
    
if (intent?.action == BluetoothAdapter.ACTION_DISCOVERY_FINISHED) {

    Toast.makeText(
        this@MainActivity,
        "Checking Chatty UUIDs...",
        Toast.LENGTH_SHORT
    ).show()

    for (device in scannedBluetoothDevices.values) {
        try {
            val started = device.fetchUuidsWithSdp()

            android.util.Log.d(
                "CHATTY_UUID",
                "UUID request for ${device.address}: $started"
            )

        } catch (e: Exception) {
            android.util.Log.e(
                "CHATTY_UUID",
                "UUID request failed: ${e.message}"
            )
        }
    }

    android.os.Handler(
        android.os.Looper.getMainLooper()
    ).postDelayed({
        showDiscoveredChattyDevicesDialog()
    }, 15000)
}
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
            text = "Location: Not updated yet"
            textSize = 15f
            setPadding(0, 16, 0, 24)
        }

        val remoteOptionButton = Button(this).apply {
            text = "REMOTE CONTROL (TRACK / ALARM BY EMAIL)"
            setOnClickListener {
                showTargetCredentialsDialog()
            }
        }

        val bluetoothOptionButton = Button(this).apply {
            text = "BLUETOOTH OPTION (ALARM / RANGE / PAIRED)"
            setOnClickListener {
                checkBluetoothPermissionsAndOpen()
            }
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
                showStopAlarmPasswordDialog()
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
        layout.addView(remoteOptionButton)
        layout.addView(bluetoothOptionButton)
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
        requestRequiredPermissionsOnStart()
    }

    private fun estimateDistanceMeters(rssi: Int): Double {
        val txPower = -59.0
        if (rssi == 0) return -1.0
        val ratio = (txPower - rssi) / 20.0
        return Math.round(10.0.pow(ratio) * 10.0) / 10.0
    }

    private fun startBluetoothAlarmServer() {
        if (listeningBluetooth) return
        listeningBluetooth = true
        thread {
            try {
                val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                serverSocket = adapter?.listenUsingRfcommWithServiceRecord("ChatyAntiTheftBT", btUuid)
                android.util.Log.d(
                "CHATTY_BT",
               "Bluetooth Alarm Server Started"
               )
                while (listeningBluetooth) {
                    val socket: BluetoothSocket? = serverSocket?.accept()
                    socket?.let { handleIncomingBtSocket(it) }
                }
            
               } catch (e: Exception) {
                 android.util.Log.e(
                 "CHATTY_BT",
                 "Bluetooth Server Error: ${e.message}",
                 e
                )
                 listeningBluetooth = false
           }

        }
    }

      
private fun requestBluetoothDiscoverable() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        if (!granted) {
            Toast.makeText(this, "Bluetooth permission required", Toast.LENGTH_SHORT).show()
            return
        }
    }

    try {
        val discoverableIntent = Intent(
            BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE
        ).apply {
            putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
        }

        startActivity(discoverableIntent)

    } catch (e: Exception) {
        Toast.makeText(
            this,
            "Discoverability failed: ${e.localizedMessage}",
            Toast.LENGTH_LONG
        ).show()
    }
}
 
private fun handleIncomingBtSocket(socket: BluetoothSocket) {
    thread {
        try {
            val input = socket.inputStream
            val buffer = ByteArray(1024)
            val bytes = input.read(buffer)

            if (bytes > 0) {
                val rawMsg = String(buffer, 0, bytes).trim()
                val parts = rawMsg.split(":", limit = 4)

                val expectedPass =
                    prefs.getString("alarm_password", "1234") ?: "1234"

                if (
                    parts.size == 4 &&
                    parts[0] == "CHATTY_DEVICE" &&
                    parts[1] == "CHATY_ANTITHEFT_V1" &&
                    parts[2] == "ALARM_ON" &&
                    parts[3] == expectedPass
                ) {
                    runOnUiThread {
                        startAlarm()
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }
}
  
private fun sendBluetoothAlarm(device: BluetoothDevice, password: String) {
    thread {
        var socket: BluetoothSocket? = null

        try {
            val adapter = (getSystemService(Context.BLUETOOTH_SERVICE)
                as BluetoothManager).adapter

            // Stop discovery before connecting
            if (adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }

            // Create RFCOMM socket using Chatty UUID
            socket = device.createRfcommSocketToServiceRecord(btUuid)

            // Connect to selected Chatty device
            socket.connect()

            // Send alarm command
            val message =
                "CHATTY_DEVICE:CHATY_ANTITHEFT_V1:ALARM_ON:$password"

            val out = socket.outputStream
            out.write(message.toByteArray(Charsets.UTF_8))
            out.flush()

            runOnUiThread {
                Toast.makeText(
                    this,
                    "Chatty alarm signal sent successfully!",
                    Toast.LENGTH_LONG
                ).show()
            }

        } catch (e: Exception) {
            runOnUiThread {
                Toast.makeText(
                    this,
                    "Connection failed: ${e.javaClass.simpleName}: ${e.localizedMessage}",
                    Toast.LENGTH_LONG
                ).show()
            }

        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }
}

    private fun promptBluetoothAlarmPassword(device: BluetoothDevice) {
        val savedPassword = prefs.getString("alarm_password", "1234") ?: "1234"
        val input = EditText(this).apply {
            hint = "Enter alarm password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        AlertDialog.Builder(this)
            .setTitle("Bluetooth Alarm Security")
            .setMessage("Enter your alarm password to trigger Bluetooth alarm:")
            .setView(input)
            .setPositiveButton("Send") { _, _ ->
                val entered = input.text.toString().trim()
                if (entered == savedPassword) {
                    sendBluetoothAlarm(device, entered)
                } else {
                    Toast.makeText(this, "Wrong password! Bluetooth alarm blocked", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
       private fun startBluetoothSignalScan(adapter: BluetoothAdapter) {
        val hasPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val connectGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.BLUETOOTH_CONNECT
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val scanGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.BLUETOOTH_SCAN
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        connectGranted && scanGranted
    } else {
        ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    if (!hasPermissions) {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        bluetoothPermissionLauncher.launch(perms)
        return
    }

    discoveredChattyDevices.clear()
           scannedBluetoothDevices.clear()
           deviceRssiMap.clear()
    try {
        if (!scanReceiverRegistered) {
           val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothDevice.ACTION_UUID)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            }
            registerReceiver(btScanReceiver, filter)
            scanReceiverRegistered = true
        }
        if (adapter.isDiscovering) {
            adapter.cancelDiscovery()
        }
        adapter.startDiscovery()
        Toast.makeText(this, "Scanning nearby Chatty devices...", Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(this, "Bluetooth scan permission required", Toast.LENGTH_SHORT).show()
    }
}
    

private fun showDiscoveredChattyDevicesDialog() {
    if (discoveredChattyDevices.isEmpty()) {
        Toast.makeText(this, "No Chatty devices found.", Toast.LENGTH_SHORT).show()
        return
    }

    val deviceLabels = discoveredChattyDevices.map { dev ->
        val devName = try {
            dev.name ?: "Chatty Phone"
        } catch (_: SecurityException) {
            "Chatty Phone"
        }

        val address = try {
            dev.address ?: "Unknown"
        } catch (_: SecurityException) {
            "Unknown"
        }

        val rssi = deviceRssiMap[address]
        val distance = if (rssi != null) {
            "~${estimateDistanceMeters(rssi)}m"
        } else {
            "Unknown distance"
        }

        "$devName | $distance | ID: $address"
    }.toTypedArray()

    AlertDialog.Builder(this)
        .setTitle("Nearby Chatty Devices")
        .setItems(deviceLabels) { _, index ->
            val selectedDevice = discoveredChattyDevices[index]
            promptBluetoothAlarmPassword(selectedDevice)
        }
        .setNegativeButton("Close", null)
        .show()
}

    private fun checkBluetoothPermissionsAndOpen() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED
            ) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN)
                != PackageManager.PERMISSION_GRANTED
            ) {
                needed.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
            ) {
                needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }

        if (needed.isNotEmpty()) {
            bluetoothPermissionLauncher.launch(needed.toTypedArray())
            return
        }
        showBluetoothPanel()
    }

    private fun showBluetoothPanel() {
        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = btManager?.adapter

        if (adapter == null) {
            Toast.makeText(this, "Bluetooth is not supported on this device", Toast.LENGTH_SHORT).show()
            return
        }

        val stateText = if (adapter.isEnabled) "ON" else "OFF"
        val bondedList: List<BluetoothDevice> = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED
            ) {
                emptyList()
            } else {
                adapter.bondedDevices?.toList() ?: emptyList()
            }
        } catch (_: SecurityException) {
            emptyList()
        }

           val blockedWords = listOf("headphone", "buds", "earbuds", "airpods", "watch", "speaker", "audio", "tws")
            val filteredBonded = bondedList.filter { dev ->
                val n = try { (dev.name ?: "").lowercase() } catch (_: SecurityException) { "" }
                blockedWords.none { n.contains(it) }
            }

            val pairedText = if (filteredBonded.isEmpty()) {
                "No Chatty/target devices found."
            } else {
                filteredBonded.joinToString("\n") { dev ->
                    val name = try { dev.name ?: "Unnamed" } catch (_: SecurityException) { "Device" }
                    "• $name (${Build.MODEL}) [${dev.address}]"
                }
            }

        val infoView = TextView(this).apply {
            text = "Bluetooth Status: $stateText\n\nPaired Devices:\n$pairedText"
            setPadding(48, 24, 48, 24)
            textSize = 14f
        }

        AlertDialog.Builder(this)
            .setTitle("Bluetooth Control (Offline Alarm & Signal)")
            .setView(infoView)
            .setPositiveButton("BT ALARM (PAIRED)") { _, _ ->
                val firstDevice = filteredBonded.firstOrNull()
                if (firstDevice != null) {
               promptBluetoothAlarmPassword(firstDevice)
                } else {
                    Toast.makeText(this, "Pair another phone via Bluetooth first", Toast.LENGTH_SHORT).show()
                }
            }
            
.setNeutralButton("SEARCH MY DEVICES") { _, _ ->
    if (adapter.isEnabled) {
        startBluetoothSignalScan(adapter)
    } else {
        enableBluetoothLauncher.launch(
            Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
        
        )
    }
}

            .setNegativeButton("BT SETTINGS") { _, _ ->
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
            .show()
    }

    private fun showTargetCredentialsDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val savedEmail = prefs.getString("saved_target_email", "") ?: ""

        val emailInput = EditText(this).apply {
            hint = "Enter target phone email"
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setText(savedEmail)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val passRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val passInput = EditText(this).apply {
            hint = "Enter account password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }

        var isPasswordVisible = false
        val eyeButton = Button(this).apply {
            text = "Show"
            textSize = 13f
            minWidth = 0
            minimumWidth = 0
            setPadding(24, 12, 24, 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                isPasswordVisible = !isPasswordVisible
                if (isPasswordVisible) {
                    passInput.inputType =
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    text = "Hide"
                } else {
                    passInput.inputType =
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    text = "Show"
                }
                passInput.setSelection(passInput.text.length)
            }
        }

        passRow.addView(passInput)
        passRow.addView(eyeButton)

        box.addView(emailInput)
        box.addView(passRow)

        AlertDialog.Builder(this)
            .setTitle("Remote Control Login")
            .setMessage("Enter the email and password of the device you want to track or ring:")
            .setView(box)
            .setPositiveButton("Connect") { _, _ ->
                val targetEmail = emailInput.text.toString().trim()
                val targetPass = passInput.text.toString().trim()
                if (targetEmail.isEmpty() || targetPass.length < 6) {
                    Toast.makeText(
                        this,
                        "Enter a valid email and at least 6-character password",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    prefs.edit().putString("saved_target_email", targetEmail).apply()
                    verifyAndOpenRemotePanel(targetEmail, targetPass)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun verifyAndOpenRemotePanel(targetEmail: String, targetPass: String) {
        Toast.makeText(this, "Verifying account...", Toast.LENGTH_SHORT).show()

        val secondaryAuth = try {
            val existing = FirebaseApp.getInstance("remote_check")
            FirebaseAuth.getInstance(existing)
        } catch (_: Exception) {
            val app = FirebaseApp.initializeApp(
                applicationContext,
                FirebaseApp.getInstance().options,
                "remote_check"
            )
            FirebaseAuth.getInstance(app)
        }

        secondaryAuth.signInWithEmailAndPassword(targetEmail, targetPass)
            .addOnSuccessListener { result ->
                val targetUid = result.user?.uid
                if (targetUid != null) {
                    saveRemoteSession(targetEmail, targetUid)
                    showRemoteActionPanel(targetEmail, targetUid)
                } else {
                    Toast.makeText(this, "UID not found", Toast.LENGTH_SHORT).show()
                }
            }
            .addOnFailureListener { e ->
                Toast.makeText(
                    this,
                    "Invalid email or password: ${e.localizedMessage}",
                    Toast.LENGTH_LONG
                ).show()
            }
    }

    private fun showRemoteActionPanel(targetEmail: String, targetUid: String) {
        val targetRef = FirebaseDatabase.getInstance(dbUrl).getReference("users").child(targetUid)
        val infoView = TextView(this).apply {
            text = "Target: $targetEmail\nLoading location..."
            setPadding(48, 24, 48, 24)
            textSize = 15f
        }

        var remoteLat: Double? = null
        var remoteLng: Double? = null
        var deviceModel = "Unknown Device"

        targetRef.child("device").child("model").addListenerForSingleValueEvent(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val modelVal = snapshot.getValue(String::class.java)
                if (!modelVal.isNullOrBlank()) {
                    deviceModel = modelVal
                }
                val latText = remoteLat?.toString() ?: "N/A"
                val lngText = remoteLng?.toString() ?: "N/A"
                infoView.text = "Target: $targetEmail ($deviceModel)\nLat: $latText\nLng: $lngText"
            }

            override fun onCancelled(error: DatabaseError) {}
        })

        targetRef.child("location").addListenerForSingleValueEvent(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val lat = snapshot.child("latitude").getValue(Double::class.java)
                val lng = snapshot.child("longitude").getValue(Double::class.java)

                if (lat != null && lng != null) {
                    remoteLat = lat
                    remoteLng = lng
                    infoView.text = "Target: $targetEmail ($deviceModel)\nLat: $lat\nLng: $lng"
                } else {
                    infoView.text = "Target: $targetEmail ($deviceModel)\nLocation not available - tap 'TRACK LOCATION'"
                }
            }

            override fun onCancelled(error: DatabaseError) {
                infoView.text = "Target: $targetEmail\nCannot read location: ${error.message}"
            }
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle("Remote Control Panel")
            .setView(infoView)
            .setPositiveButton("RING ALARM", null)
            .setNeutralButton("TRACK LOCATION", null)
            .setNegativeButton("LOCK PHONE", null)
            .create()

        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener {
            onRemotePanelClosed()
        }
        dialog.show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            sendRemoteCommandToTarget(
                targetUid = targetUid,
                commandKey = "alarm",
                statusMessage = "Alarm command sent to $targetEmail"
            )
        }

        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            sendRemoteCommandToTarget(
                targetUid = targetUid,
                commandKey = "locate",
                statusMessage = "Location update command sent"
            )
            if (remoteLat != null && remoteLng != null) {
                openInGoogleMaps(remoteLat!!, remoteLng!!)
            }
        }

        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setOnClickListener {
            sendRemoteCommandToTarget(
                targetUid = targetUid,
                commandKey = "lock",
                statusMessage = "Lock command sent"
            )
        }
    }

    private fun setupFirebaseForUser(uid: String, email: String) {
        val db = FirebaseDatabase.getInstance(dbUrl)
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
                    ref.child("commands").child("alarm").setValue(false)
                    startAlarm()
                } else if (isAlarmPlaying) {
                    Toast.makeText(
                        this@MainActivity,
                        "Enter password to stop alarm",
                        Toast.LENGTH_SHORT
                    ).show()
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
            Toast.makeText(this, "Alarm started! Enter password to stop", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to start alarm: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showStopAlarmPasswordDialog() {
        val savedPassword = prefs.getString("alarm_password", "1234") ?: "1234"
        val input = EditText(this).apply {
            hint = "Enter alarm stop password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        AlertDialog.Builder(this)
            .setTitle("Stop Alarm Password")
            .setMessage("Enter the correct password to stop the alarm!")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("Stop") { _, _ ->
                val entered = input.text.toString().trim()
                if (entered == savedPassword) {
                    stopAlarmForceInternal()
                    userRef?.child("commands")?.child("alarm")?.setValue(false)
                    Toast.makeText(this, "Correct password! Alarm stopped", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        this,
                        "Wrong password! Alarm not stopped",
                        Toast.LENGTH_SHORT
                    ).show()
                    if (!isAlarmPlaying) {
                        startAlarm()
                    }
                    showStopAlarmPasswordDialog()
                }
            }
            .setNegativeButton("Cancel") { dialog, _ ->
                dialog.dismiss()
                Toast.makeText(this, "Stop alarm cancelled", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showChangePasswordDialog() {
        val currentSaved = prefs.getString("alarm_password", "1234") ?: "1234"
        val input = EditText(this).apply {
            hint = "New password (current: $currentSaved)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        AlertDialog.Builder(this)
            .setTitle("Set Alarm Password")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val newPass = input.text.toString().trim()
                if (newPass.length < 4) {
                    Toast.makeText(this, "Enter at least 4 characters", Toast.LENGTH_SHORT).show()
                } else {
                    prefs.edit().putString("alarm_password", newPass).apply()
                    Toast.makeText(this, "New alarm password saved", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun stopAlarmForceInternal() {
        try {
            ringtone?.stop()
        } catch (_: Exception) {
        }
        ringtone = null
        isAlarmPlaying = false

        try {
            val stopServiceIntent = Intent(this, RemoteCommandService::class.java).apply {
                action = "ACTION_STOP_ALARM"
            }
            ContextCompat.startForegroundService(this, stopServiceIntent)
        } catch (_: Exception) {
        }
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
            locationText.text = "Location:\nLat: $lat\nLng: $lng"

            userRef?.child("location")?.setValue(
                mapOf(
                    "latitude" to lat,
                    "longitude" to lng,
                    "mapLink" to mapUrl,
                    "updatedAt" to System.currentTimeMillis()
                )
             )

            Toast.makeText(this, "Location fetched", Toast.LENGTH_SHORT).show()
            if (openMapAfter) {
                openInGoogleMaps(lat, lng)
            }
        } else {
            Toast.makeText(
                this,
                "Location not found - turn on Location/GPS and try again",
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
        listeningBluetooth = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        if (scanReceiverRegistered) {
            try {
                unregisterReceiver(btScanReceiver)
            } catch (_: Exception) {
            }
            scanReceiverRegistered = false
        }
        commandsListener?.let { listener ->
            userRef?.child("commands")?.removeEventListener(listener)
        }
        stopAlarmForceInternal()
        super.onDestroy()
    }
}
