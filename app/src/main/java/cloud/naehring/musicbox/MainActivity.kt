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

    private val serviceUuid = "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
    private val charPlaybackUuid = "beb5483e-36e1-4688-b7f5-ea07361b26a8"
    private val charControlUuid = "1c95d5e3-d8f7-413a-bf3d-7a2e5d7be87e"
    private val charDebugUuid = "6e400003-b5a3-f393-e0a9-e50e24dcca9e"
    private val charStateUuid = "7e400004-b5a3-f393-e0a9-e50e24dcca9e"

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

        // Setup button listeners
        btnNext.setOnClickListener { sendCommand("NEXT") }
        btnPrev.setOnClickListener { sendCommand("PREV") }
        btnPause.setOnClickListener { sendCommand("PAUSE") }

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
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt?, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    appendDebugLog("Services discovered\n")

                    val service = gatt?.getService(UUID.fromString(serviceUuid))

                    if (service == null) {
                        appendDebugLog("ERROR: MusicBox service not found\n")
                        return
                    }

                    // Enable notifications for playback info
                    val playbackChar = service.getCharacteristic(UUID.fromString(charPlaybackUuid))
                    enableNotifications(gatt, playbackChar)

                    // Enable notifications for state
                    val stateChar = service.getCharacteristic(UUID.fromString(charStateUuid))
                    enableNotifications(gatt, stateChar)

                    // Enable notifications for debug
                    val debugChar = service.getCharacteristic(UUID.fromString(charDebugUuid))
                    enableNotifications(gatt, debugChar)

                    appendDebugLog("Notifications enabled\n")
                }
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                val data = String(value)

                when (characteristic.uuid.toString()) {
                    charPlaybackUuid -> {
                        try {
                            val json = JSONObject(data)
                            val track = json.getInt("track")
                            val total = json.getInt("total")
                            val file = json.getString("file")
                            val volume = json.getInt("volume")

                            runOnUiThread {
                                tvTrackInfo.text = getString(R.string.track_info, track, total, file)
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
                                tvState.text = getString(R.string.state_info, state, heap/1024, uptime)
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

    private fun enableNotifications(gatt: BluetoothGatt?, characteristic: BluetoothGattCharacteristic?) {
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