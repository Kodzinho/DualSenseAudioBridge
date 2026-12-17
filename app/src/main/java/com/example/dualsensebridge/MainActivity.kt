package com.example.dualsensebridge

import android.app.Activity
import android.content.*
import android.hardware.usb.*
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.app.PendingIntent
import android.widget.*
import android.view.ViewGroup

class MainActivity : Activity() {
    private lateinit var usb: UsbManager
    private var device: UsbDevice? = null
    private var projectionManager: MediaProjectionManager? = null
    private val USB_PERMISSION = "com.example.dualsensebridge.USB_PERMISSION"
    private val projectionRequest = 2001
    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == USB_PERMISSION) {
                synchronized(this) {
                    if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED,false)) {
                        device = i.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                        Toast.makeText(this@MainActivity,"DualSense autorizado",Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usb=getSystemService(USB_SERVICE) as UsbManager
        projectionManager=getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val layout=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(32,48,32,32) }
        val title=TextView(this).apply { text="DualSense Audio Bridge"; textSize=24f }
        val status=TextView(this).apply { text="Conecte o DualSense via USB-C e autorize o acesso." }
        val volume=SeekBar(this).apply { max=127; progress=48 }
        val volLabel=TextView(this).apply { text="Volume: 48 / 127" }
        volume.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s:SeekBar?,v:Int,user:Boolean) { volLabel.text="Volume: $v / 127"; if(user) AudioBridgeService.setVolume(v) }
            override fun onStartTrackingTouch(s:SeekBar?) {}
            override fun onStopTrackingTouch(s:SeekBar?) {}
        })
        val permission=Button(this).apply { text="Autorizar DualSense"; setOnClickListener { findDevice(); status.text="Solicitação USB enviada." } }
        val start=Button(this).apply { text="Iniciar captura e áudio"; setOnClickListener {
            val d=device ?: findDevice().also { status.text="Autorize o controle na janela USB e toque Iniciar novamente." }.let { null }
            if(d!=null) projectionManager?.let { startActivityForResult(it.createScreenCaptureIntent(),projectionRequest) }
        } }
        val stop=Button(this).apply { text="Parar"; setOnClickListener { stopService(Intent(this@MainActivity,AudioBridgeService::class.java)); status.text="Parado." } }
        layout.addView(title); layout.addView(status); layout.addView(permission); layout.addView(volLabel); layout.addView(volume); layout.addView(start); layout.addView(stop)
        setContentView(layout)
        val filter=IntentFilter(USB_PERMISSION)
        if(android.os.Build.VERSION.SDK_INT>=33) registerReceiver(usbReceiver,filter,Context.RECEIVER_NOT_EXPORTED) else registerReceiver(usbReceiver,filter)
        findDevice()
    }
    private fun findDevice(): UsbDevice? {
        val d=usb.deviceList.values.firstOrNull { it.vendorId==0x054c && it.productId==0x0ce6 }
        if(d!=null) {
            device=d
            if(!usb.hasPermission(d)) {
                val pi=PendingIntent.getBroadcast(this,0,Intent(USB_PERMISSION).setPackage(packageName),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                usb.requestPermission(d,pi)
            }
        } else Toast.makeText(this,"DualSense não encontrado.",Toast.LENGTH_LONG).show()
        return d
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==projectionRequest && resultCode==RESULT_OK && data!=null) {
            val d=device ?: return
            if(!usb.hasPermission(d)) { findDevice(); return }
            val connection=usb.openDevice(d) ?: return
            val intent=Intent(this,AudioBridgeService::class.java).apply {
                putExtra(AudioBridgeService.EXTRA_FD,connection.fileDescriptor)
                putExtra(AudioBridgeService.EXTRA_PROJECTION_CODE,resultCode)
                putExtra(AudioBridgeService.EXTRA_PROJECTION_DATA,data)
                putExtra(AudioBridgeService.EXTRA_VOLUME,48)
            }
            startForegroundService(intent)
        }
    }
    override fun onDestroy() { try{unregisterReceiver(usbReceiver)}catch(_:Exception){}; super.onDestroy() }
}
