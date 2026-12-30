package com.metrostart.launcher

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build

/** Use the same display policy for HOME and for the separate split task. */
internal fun Activity.compactWideScreen(width: Int, height: Int, density: Float): Boolean =
    Build.VERSION.SDK_INT >= 30 && WindowSizing.compactWide(width, height, density,
        packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE), isInMultiWindowMode)
