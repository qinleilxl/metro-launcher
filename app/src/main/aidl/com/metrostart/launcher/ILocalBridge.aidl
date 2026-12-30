package com.metrostart.launcher;

import com.metrostart.launcher.INavigationGrant;
import com.metrostart.launcher.IWindowEngine;

// Only returned to the launcher that initiated this activation.
interface ILocalBridge {
    IWindowEngine openWindows();
    INavigationGrant navigation();
    oneway void stop();
    boolean setOppoHomeReturn(boolean enabled);
}
