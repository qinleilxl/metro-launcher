package com.metrostart.launcher;

interface INavigationGrant {
    boolean setGranted(boolean grant) = 0;
    boolean setDefaultHome() = 1;
    // Reserved Shizuku user-service teardown transaction.
    oneway void destroy() = 16777114;
}
