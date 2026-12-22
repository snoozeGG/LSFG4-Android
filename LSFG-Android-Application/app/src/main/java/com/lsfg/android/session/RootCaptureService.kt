package com.lsfg.android.session

import android.content.Intent
import android.os.IBinder
import com.lsfg.android.shizuku.IControllerCallback
import com.lsfg.android.shizuku.IShizukuCaptureService
import com.lsfg.android.shizuku.IShizukuFrameCallback
import com.topjohnwu.superuser.ipc.RootService

class RootCaptureService : RootService() {

    override fun onBind(intent: Intent): IBinder = Impl()

    inner class Impl : IShizukuCaptureService.Stub() {

        private var worker: PrivilegedCaptureWorker? = null

        private val touchLimit = TouchLimit()

        override fun liftTouchLimit(client: IBinder?, knownOriginal: String?): String? = touchLimit.lift(client, knownOriginal)

        override fun restoreTouchLimit(original: String): Boolean = touchLimit.restoreTo(original)

        private var sticks: StickWatcher? = null

        @Synchronized
        override fun watchSticks(callback: IControllerCallback) {
            sticks?.finish()
            sticks = StickWatcher(callback).also { it.start() }
        }

        @Synchronized
        override fun startCapture(
            targetUid: Int,
            width: Int,
            height: Int,
            maxFps: Int,
            callback: IShizukuFrameCallback,
        ) {
            stopCapture()
            worker = PrivilegedCaptureWorker("Root", targetUid, width, height, maxFps, callback).also { it.start() }
        }

        @Synchronized
        override fun stopCapture() {
            worker?.finish()
            worker = null
        }

        override fun describeBackend(): String =
            "root uid=${android.os.Process.myUid()} sdk=${android.os.Build.VERSION.SDK_INT}"

        override fun destroy() {
            runCatching { touchLimit.restore() }
            stopCapture()
            sticks?.finish()
            System.exit(0)
        }
    }
}
