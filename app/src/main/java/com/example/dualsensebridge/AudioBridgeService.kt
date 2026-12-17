package com.example.dualsensebridge

import android.app.*
import android.content.Intent
import android.media.*
import android.media.projection.MediaProjection
import android.os.*
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

class AudioBridgeService : Service() {
    companion object {
        const val EXTRA_FD="usb_fd"
        const val EXTRA_PROJECTION_CODE="projection_code"
        const val EXTRA_PROJECTION_DATA="projection_data"
        const val EXTRA_VOLUME="volume"
        private const val TAG="DSAudioService"
        private const val CHANNEL="ds_audio"
        @JvmStatic external fun nativeStart(fd:Int,volume:Int):Int
        @JvmStatic external fun nativeSetVolume(volume:Int):Int
        @JvmStatic external fun nativeWrite(pcm:ShortArray,frames:Int):Int
        @JvmStatic external fun nativeStop()
        fun setVolume(v:Int) { try { nativeSetVolume(v) } catch(_:Throwable) {} }
        init { System.loadLibrary("ds_bridge") }
    }
    private var projection:MediaProjection?=null
    private var recorder:AudioRecord?=null
    private var worker:Thread?=null
    private val active=AtomicBoolean(false)
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent==null) { stopSelf(); return START_NOT_STICKY }
        createChannel()
        val notification=Notification.Builder(this,CHANNEL).setContentTitle("DualSense Audio Bridge").setContentText("Capturando áudio para o controle").setSmallIcon(android.R.drawable.ic_media_play).build()
        if(Build.VERSION.SDK_INT>=29) startForeground(7,notification,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(7,notification)
        val code=intent.getIntExtra(EXTRA_PROJECTION_CODE,0)
        val data=intent.getParcelableExtra<Intent>(EXTRA_PROJECTION_DATA) ?: run { stopSelf(); return START_NOT_STICKY }
        val fd=intent.getIntExtra(EXTRA_FD,-1)
        val vol=intent.getIntExtra(EXTRA_VOLUME,48)
        val mgr=getSystemService(MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
        projection=mgr.getMediaProjection(code,data)
        val rc=nativeStart(fd,vol)
        if(rc!=0) { Log.e(TAG,"nativeStart failed: $rc"); stopSelf(); return START_NOT_STICKY }
        startCapture()
        return START_NOT_STICKY
    }
    private fun createChannel() {
        if(Build.VERSION.SDK_INT>=26) getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL,"DualSense Audio",NotificationManager.IMPORTANCE_LOW))
    }
    private fun startCapture() {
        val config=AudioPlaybackCaptureConfiguration.Builder(projection!!)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .build()
        val format=AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val min=AudioRecord.getMinBufferSize(48000,AudioFormat.CHANNEL_IN_STEREO,AudioFormat.ENCODING_PCM_16BIT)
        recorder=AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(maxOf(min,19200)).setAudioPlaybackCaptureConfig(config).build()
        if(recorder?.state!=AudioRecord.STATE_INITIALIZED) { stopBridge(); return }
        active.set(true); recorder?.startRecording()
        worker=Thread {
            val samples=ShortArray(480*2)
            while(active.get()) {
                val n=recorder?.read(samples,0,samples.size,AudioRecord.READ_BLOCKING) ?: -1
                if(n>0) {
                    val frames=n/2
                    val result=nativeWrite(samples,frames)
                    if(result!=0) { Log.e(TAG,"nativeWrite: $result"); break }
                } else if(n<0) { Log.e(TAG,"AudioRecord read: $n"); break }
            }
            if(active.get()) stopBridge()
        }.apply { name="AudioCapture"; start() }
    }
    private fun stopBridge() {
        if(!active.getAndSet(false)) { nativeStop(); stopSelf(); return }
        try { recorder?.stop() } catch(_:Exception) {}
        try { worker?.takeIf { it!==Thread.currentThread() }?.join(500) } catch(_:Exception) {}
        recorder?.release(); recorder=null
        nativeStop()
        projection?.stop(); projection=null
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }
    override fun onDestroy() { stopBridge(); super.onDestroy() }
}
