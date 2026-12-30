package com.metrostart.launcher;

// A one-shot callback bound by HOME to the user's selected instance.
interface IWindowStarter {
    boolean launch(int displayId);
}
