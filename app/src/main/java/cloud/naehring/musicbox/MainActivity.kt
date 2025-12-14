package cloud.naehring.musicbox

import android.Manifest
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.*

class MainActivity : AppCompatActivity() {

    private val serviceUuid = "adb18dc5-9d83-408e-afe7-9b19faa130a5"
    private val charPlaybackUuid = "aa0d9e11-c2b2-46cd-8d50-99a1dbbc22ec"
    private val charControlUuid = "02d22a93-100e-4a10-b4ab-f2a0c8efb538"
    private val charDebugUuid = "c68e8ebd-c2c1-40b6-8731-19a4605e424b"
    private val charStateUuid = "48e8dc38-e760-4547-a4ed-727dff06a90b"

    private val permissionRequestCode = 1

    private var bluetoothGatt: BluetoothGatt? = null
    private var bluetoothAdapter: BluetoothAdapter? = null

    // UI Elements
    private lateinit var tvTrackInfo: TextView
    private lateinit var tvState: TextView
    private lateinit var tvDebug: TextView
    private lateinit var scrollViewDebug: ScrollView
    private lateinit var seekBarVolume: SeekBar
    private lateinit var btnNext: Button
    private lateinit var btnPrev: Button
    private lateinit var btnPause: Button
    private lateinit var topAppBar: com.google.android.material.appbar.MaterialToolbar
    private lateinit var layoutDebugContainer: LinearLayout
    private lateinit var btnDebugCommands: Button
    private var isDebugVisible = false

    // Queue to handle sequential enabling of notifications
    private val setupQueue: Queue<BluetoothGattCharacteristic> = LinkedList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Initialize UI
        tvTrackInfo = findViewById(R.id.tvTrackInfo)
        tvState = findViewById(R.id.tvState)
        tvDebug = findViewById(R.id.tvDebug)
        scrollViewDebug = findViewById(R.id.scrollViewDebug)
        seekBarVolume = findViewById(R.id.seekBarVolume)
        btnNext = findViewById(R.id.btnNext)
        btnPrev = findViewById(R.id.btnPrev)
        btnPause = findViewById(R.id.btnPause)
        layoutDebugContainer = findViewById(R.id.layoutDebugContainer)
        btnDebugCommands = findViewById(R.id.btnDebugCommands)
        topAppBar = findViewById(R.id.topAppBar)

        // Setup button listeners
        btnNext.setOnClickListener { sendCommand("NEXT") }
        btnPrev.setOnClickListener { sendCommand("PREV") }
        btnPause.setOnClickListener { sendCommand("PAUSE") }

        // Setup Toolbar Menu Click
        topAppBar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.action_debug -> {
                    toggleDebugSection()
                    true
                }

                else -> false
            }
        }

        // Setup Debug Commands Button
        btnDebugCommands.setOnClickListener {
            showDebugCommandDialog()
        }

        seekBarVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    sendCommand("VOL:$progress")
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // Initialize Bluetooth
        val bluetoothManager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothAdapter = bluetoothManager.adapter

        // Check permissions and start scan
        if (checkPermissions()) {
            scanForMusicBox()
        } else {
            requestPermissions()
        }
    }

    private fun toggleDebugSection() {
        isDebugVisible = !isDebugVisible

        if (isDebugVisible) {
            layoutDebugContainer.visibility = android.view.View.VISIBLE
            // Send command to ESP32 to START sending logs
            sendCommand("DEBUG_START")
        } else {
            layoutDebugContainer.visibility = android.view.View.GONE
            // Send command to ESP32 to STOP sending logs (save bandwidth)
            sendCommand("DEBUG_STOP")
        }
    }

    private fun showDebugCommandDialog() {
        val commands = arrayOf("Show full folder tree", "Reboot", "Status Report")
        val commandCodes =
            arrayOf("CMD:TREE", "CMD:REBOOT", "CMD:STATUS") // Map readable names to actual codes

        val builder = androidx.appcompat.app.AlertDialog.Builder(this)
        builder.setTitle("Select Debug Command")
        builder.setItems(commands) { _, which ->
            val selectedCode = commandCodes[which]
            sendCommand(selectedCode)
            appendDebugLog("Command sent: ${commands[which]}\n")
        }
        builder.setNegativeButton("Cancel", null)
        builder.show()
    }

    private fun appendDebugLog(message: String) {
        runOnUiThread {
            tvDebug.append(message)
            scrollViewDebug.post {
                scrollViewDebug.fullScroll(ScrollView.FOCUS_DOWN)
            }
        }
    }

    private fun checkPermissions(): Boolean {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        } else {
            arrayOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }

        return permissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestPermissions() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        } else {
            arrayOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }

        ActivityCompat.requestPermissions(this, permissions, permissionRequestCode)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == permissionRequestCode) {
            if (grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                scanForMusicBox()
            } else {
                tvState.text = getString(R.string.permissions_denied)
                appendDebugLog("ERROR: Bluetooth permissions denied\n")
            }
        }
    }

    private fun scanForMusicBox() {
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_SCAN
            ) != PackageManager.PERMISSION_GRANTED &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        ) {
            return
        }

        tvState.text = getString(R.string.status_scanning)
        appendDebugLog("Starting BLE scan...\n")

        val scanner = bluetoothAdapter?.bluetoothLeScanner

        val scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                if (ActivityCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.BLUETOOTH_CONNECT
                    ) != PackageManager.PERMISSION_GRANTED &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ) {
                    return
                }

                result?.device?.let { device ->
                    val deviceName = device.name
                    if (deviceName == "MusicBox") {
                        appendDebugLog("Found MusicBox! Connecting...\n")
                        scanner?.stopScan(this)
                        connectToDevice(device)
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                runOnUiThread {
                    tvState.text = getString(R.string.scan_failed, errorCode)
                }
                appendDebugLog("ERROR: Scan failed with code $errorCode\n")
            }
        }

        scanner?.startScan(scanCallback)
    }

    private fun processNextNotify(gatt: BluetoothGatt?) {
        val characteristic = setupQueue.poll() // Get next item

        if (characteristic != null) {
            // Your existing enableNotifications function already handles the permission check
            enableNotifications(gatt, characteristic)
        } else {
            appendDebugLog("All notifications setup complete!\n")

            // OPTIONAL: Send a command to refresh data once connected and subscribed
            // sendCommand("CMD:STATUS")
        }
    }

    private fun connectToDevice(device: BluetoothDevice) {
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        ) {
            return
        }

        bluetoothGatt = device.connectGatt(this, false, object : BluetoothGattCallback() {

            override fun onConnectionStateChange(gatt: BluetoothGatt?, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    runOnUiThread {
                        tvState.text = getString(R.string.status_connected)
                    }
                    appendDebugLog("Connected successfully!\n")

                    if (ActivityCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.BLUETOOTH_CONNECT
                        ) == PackageManager.PERMISSION_GRANTED ||
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    ) {
                        gatt?.discoverServices()
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    runOnUiThread {
                        tvState.text = getString(R.string.status_disconnected_short)
                    }
                    appendDebugLog("Disconnected from MusicBox\n")

                    // Close the dead GATT and restart scanning
                    if (ActivityCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.BLUETOOTH_CONNECT
                        ) == PackageManager.PERMISSION_GRANTED ||
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    ) {
                        gatt?.close() // Always close a dead connection
                        bluetoothGatt = null // Reset the reference

                        // Restart the scan to find the device again when it reboots
                        scanForMusicBox()
                    }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt?, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    appendDebugLog("Services discovered. Starting setup...\n")
                    val service = gatt?.getService(UUID.fromString(serviceUuid))

                    if (service == null) {
                        appendDebugLog("ERROR: Service not found\n")
                        return
                    }

                    // 1. Reset the queue
                    setupQueue.clear()

                    // 2. Add all characteristics we want to listen to into the queue
                    service.getCharacteristic(UUID.fromString(charPlaybackUuid))?.let { setupQueue.add(it) }
                    service.getCharacteristic(UUID.fromString(charStateUuid))?.let { setupQueue.add(it) }
                    service.getCharacteristic(UUID.fromString(charDebugUuid))?.let { setupQueue.add(it) }

                    // 3. Permission Check for MTU Request
                    if (ActivityCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.BLUETOOTH_CONNECT
                        ) != PackageManager.PERMISSION_GRANTED &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ) {
                        appendDebugLog("ERROR: Missing permissions for MTU request\n")
                        return
                    }

                    // 4. Request higher MTU (Allows ~500 bytes per message)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        appendDebugLog("Requesting MTU 512...\n")
                        val success = gatt?.requestMtu(512)
                        if (success == false) {
                            appendDebugLog("MTU Request returned false. Proceeding with default.\n")
                            processNextNotify(gatt)
                        }
                    } else {
                        // For very old devices, skip MTU and go straight to queue
                        processNextNotify(gatt)
                    }
                } else {
                    appendDebugLog("Service discovery failed with status: $status\n")
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt?, mtu: Int, status: Int) {
                super.onMtuChanged(gatt, mtu, status)
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    appendDebugLog("MTU changed to $mtu. Enabling notifications...\n")
                } else {
                    appendDebugLog("MTU change failed. Continuing anyway...\n")
                }
                // Once MTU is set, start the notification chain
                processNextNotify(gatt)
            }

            override fun onDescriptorWrite(gatt: BluetoothGatt?, descriptor: BluetoothGattDescriptor?, status: Int) {
                super.onDescriptorWrite(gatt, descriptor, status)
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    val charName = when (descriptor?.characteristic?.uuid.toString()) {
                        charPlaybackUuid -> "Playback"
                        charStateUuid -> "State"
                        charDebugUuid -> "Debug"
                        else -> "Unknown"
                    }
                    appendDebugLog("$charName notifications enabled.\n")

                    // Recursive Step: Process the next item in the queue
                    processNextNotify(gatt)
                } else {
                    appendDebugLog("ERROR writing descriptor: $status\n")
                }
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                handleCharacteristicUpdate(characteristic, value)
            }

            // Legacy API (Android 12 and below)
            @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                // In legacy, the value is stored inside the characteristic object
                handleCharacteristicUpdate(characteristic, characteristic.value)
            }

            // Shared Logic for processing data
            private fun handleCharacteristicUpdate(
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                val data = String(value)
                appendDebugLog("Characteristic update: " + data + "\n")

                when (characteristic.uuid.toString()) {

                    charPlaybackUuid -> {
                        try {
                            val json = JSONObject(data)
                            val track = json.getInt("track")
                            val total = json.getInt("total")
                            val file = json.getString("file")
                            val volume = json.getInt("volume")

                            runOnUiThread {
                                tvTrackInfo.text =
                                    getString(R.string.track_info, track, total, file)
                                seekBarVolume.progress = volume
                            }
                        } catch (err: Exception) {
                            appendDebugLog("ERROR parsing playback: " + err.message + "\n")
                        }
                    }

                    charStateUuid -> {
                        try {
                            val json = JSONObject(data)
                            val state = json.getString("state")
                            val heap = json.getInt("heap")
                            val uptime = json.getInt("uptime")

                            runOnUiThread {
                                tvState.text =
                                    getString(R.string.state_info, state, heap / 1024, uptime)
                            }
                        } catch (err: Exception) {
                            appendDebugLog("ERROR parsing state: " + err.message + "\n")
                        }
                    }

                    charDebugUuid -> {
                        appendDebugLog(data + "\n")
                    }
                }
            }
        })
    }

    private fun enableNotifications(
        gatt: BluetoothGatt?,
        characteristic: BluetoothGattCharacteristic?
    ) {
        if (characteristic == null) return

        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        ) {
            return
        }

        gatt?.setCharacteristicNotification(characteristic, true)

        val descriptor = characteristic.getDescriptor(
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        )
        descriptor?.let {
            gatt?.writeDescriptor(
                it,
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            )
        }
    }

    private fun sendCommand(command: String) {
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        ) {
            return
        }

        val service = bluetoothGatt?.getService(UUID.fromString(serviceUuid))
        val controlChar = service?.getCharacteristic(UUID.fromString(charControlUuid))

        if (controlChar != null) {
            val commandBytes = command.toByteArray()
            bluetoothGatt?.writeCharacteristic(
                controlChar,
                commandBytes,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            )
            appendDebugLog("Sent: $command\n")
        } else {
            appendDebugLog("ERROR: Control characteristic not found\n")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED ||
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S
        ) {
            bluetoothGatt?.close()
        }
    }
}