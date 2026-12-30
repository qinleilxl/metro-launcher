package com.metrostart.launcher;

import android.view.MotionEvent;
import android.view.Surface;
import com.metrostart.launcher.IWindowStarter;

// One engine per Metro multitasking session on either backend.
interface IWindowEngine {
    const int UNSUPPORTED = -1;
    const int NO_APP = -2;
    const int BAD_DISPLAY = -3;
    const int START_FAILED = -4;
    const int FULL = -5;
    const int SERVICE_ERROR = -6;
    const int LOCKED = -7;
    const int INPUT_DENIED = -8;

    // A positive result identifies a display owned by this service only.
    int open(String component, in Surface surface, int width, int height, int dpi, boolean split,
             IWindowStarter starter) = 0;
    boolean resize(int displayId, int width, int height, int dpi) = 1;
    boolean attach(int displayId, in @nullable Surface surface) = 2;
    boolean touch(int displayId, in MotionEvent event) = 3;
    boolean back(int displayId) = 4;
    void close(int displayId) = 5;
    boolean isEmpty(int displayId) = 6;
    // Stable launcher ids only. The service resolves and checks each one again on open.
    String[] cloneApps() = 7;
    boolean needsSelection(int displayId) = 8;
    // Only a previously verified task of this virtual display can return.
    boolean restoreTask(int displayId, int workspaceId) = 9;
    // Instance ids only, in phone task order, for the workspace app strip.
    String[] recentApps() = 10;
    // Only the verified task on this display can have paused sessions to resume.
    boolean setStagePlaybackPaused(int displayId, boolean paused) = 11;
    oneway void destroy() = 16777114;
}
