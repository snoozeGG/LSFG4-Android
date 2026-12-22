package com.lsfg.android.shizuku;

import com.lsfg.android.shizuku.IControllerCallback;
import com.lsfg.android.shizuku.IShizukuFrameCallback;

interface IShizukuCaptureService {
    void startCapture(int targetUid, int width, int height, int maxFps, IShizukuFrameCallback callback) = 1;
    void stopCapture() = 2;
    String describeBackend() = 3;
    void watchSticks(IControllerCallback callback) = 4;
    /** Lets taps through a solid overlay until restored or `client` dies. See TouchLimit. */
    @nullable String liftTouchLimit(IBinder client, @nullable String knownOriginal) = 5;
    boolean restoreTouchLimit(String original) = 6;
    /** Keeps the screen from slowing down until restored or `client` dies. See RefreshFloor. */
    String readScreenRate(float hz) = 7;
    boolean raiseScreenRate(IBinder client, int step, String before) = 8;
    boolean restoreScreenRate(String before) = 9;
    void destroy() = 16777114;
}
