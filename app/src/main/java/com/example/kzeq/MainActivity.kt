package com.example.kzeq

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.*
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*

class MainActivity : Activity() {
    private val ACTION_PERM = "com.example.kzeq.USB_PERMISSION"
    private lateinit var usb: UsbManager
    private var conn: UsbDeviceConnection? = null
    private var iface: UsbInterface? = null
    private var epOut: UsbEndpoint? = null
    private var epIn: UsbEndpoint? = null

    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var twice: CheckBox
    private val fFreq = ArrayList<EditText>()
    private val fGain = ArrayList<EditText>()
    private val fQ = ArrayList<EditText>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == ACTION_PERM) {
                val granted = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                if (granted) openDevice() else say("Permission denied")
            }
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        usb = getSystemService(USB_SERVICE) as UsbManager
        val f = IntentFilter(ACTION_PERM)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, f)
        buildUi()
    }

    override fun onDestroy() { super.onDestroy(); unregisterReceiver(receiver); closeDevice() }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32) }
        status = TextView(this).apply { text = "Not connected"; textSize = 16f }
        val connect = Button(this).apply { text = "Connect dongle"; setOnClickListener { connect() } }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, Presets.all.map { it.name })
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = fill(Presets.all[pos])
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        root.addView(status); root.addView(connect); root.addView(spinner)
        for (i in 0 until 5) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun field(hint: String, list: ArrayList<EditText>) = EditText(this).apply {
                this.hint = hint
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                list.add(this)
                row.addView(this, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            field("Hz", fFreq); field("gain dB", fGain); field("Q", fQ)
            root.addView(row)
        }
        twice = CheckBox(this).apply { text = "Send twice (like the vendor app)"; isChecked = true }
        val apply = Button(this).apply { text = "Apply EQ to dongle"; setOnClickListener { apply() } }
        log = TextView(this).apply { textSize = 11f; typeface = android.graphics.Typeface.MONOSPACE }
        logScroll = ScrollView(this).apply { addView(log) }
        root.addView(twice); root.addView(apply)
        root.addView(logScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        fill(Presets.all[0])
    }

    private fun fill(p: Preset) {
        for (i in 0 until 5) {
            fFreq[i].setText(p.bands[i].freq.toString())
            fGain[i].setText(p.bands[i].gainDb.toString())
            fQ[i].setText(p.bands[i].q.toString())
        }
    }

    private fun say(m: String) = runOnUiThread { log.append(m + "\n"); logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) } }
    private fun hex(b: ByteArray, n: Int = b.size) = (0 until n).joinToString("") { "%02x".format(b[it]) }

    private fun connect() {
        val dev = usb.deviceList.values.firstOrNull { it.vendorId == KzProtocol.VID && it.productId == KzProtocol.PID }
        if (dev == null) { say("Dongle not found. Plug it in (USB-C) and retry."); return }
        if (usb.hasPermission(dev)) { openDevice(); return }
        val intent = Intent(ACTION_PERM).setPackage(packageName)
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        usb.requestPermission(dev, PendingIntent.getBroadcast(this, 0, intent, flags))
    }

    private fun openDevice() {
        closeDevice()
        val dev = usb.deviceList.values.firstOrNull { it.vendorId == KzProtocol.VID && it.productId == KzProtocol.PID } ?: return
        val c = usb.openDevice(dev) ?: run { say("openDevice failed"); return }
        var found: UsbInterface? = null
        for (i in 0 until dev.interfaceCount) {
            val itf = dev.getInterface(i)
            if (itf.id == KzProtocol.HID_INTERFACE && itf.interfaceClass == UsbConstants.USB_CLASS_HID) found = itf
        }
        if (found == null) { say("HID interface 2 not found"); c.close(); return }
        if (!c.claimInterface(found, true)) { say("claimInterface failed"); c.close(); return }
        for (i in 0 until found.endpointCount) {
            val e = found.getEndpoint(i)
            if (e.address == KzProtocol.EP_OUT) epOut = e
            if (e.address == KzProtocol.EP_IN) epIn = e
        }
        if (epOut == null || epIn == null) { say("Endpoints not found"); c.close(); return }
        conn = c; iface = found
        runOnUiThread { status.text = "Connected: ${dev.productName ?: "KZ dongle"}" }
        say("Connected. Interface 2 claimed.")
    }

    private fun closeDevice() {
        try { iface?.let { conn?.releaseInterface(it) }; conn?.close() } catch (_: Exception) {}
        conn = null; iface = null; epOut = null; epIn = null
    }

    private fun apply() {
        if (conn == null) { say("Connect first."); return }
        val bands = try {
            (0 until 5).map {
                Band(fFreq[it].text.toString().toInt(), fGain[it].text.toString().toFloat(), fQ[it].text.toString().toFloat())
            }
        } catch (e: Exception) { say("Invalid number in the table."); return }
        val packets = KzProtocol.presetPackets(bands, twice.isChecked)
        Thread {
            val c = conn ?: return@Thread
            var ok = 0
            val rx = ByteArray(16)
            for (p in packets) {
                val w = c.bulkTransfer(epOut, p, p.size, 500)
                var ack = false
                var tries = 0
                while (!ack && tries++ < 4) {
                    val r = c.bulkTransfer(epIn, rx, rx.size, 300)
                    if (r > 0 && rx[0] == 0x4B.toByte()) { ack = true; say("tx ${hex(p)} -> rx ${hex(rx, r)}") }
                }
                if (w < 0) { say("write failed at ${hex(p)}"); return@Thread }
                if (!ack) say("tx ${hex(p)} -> no ack") else ok++
            }
            say("Done: $ok/${packets.size} acknowledged.")
        }.start()
    }
}
