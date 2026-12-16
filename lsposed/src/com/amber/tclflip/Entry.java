package com.amber.tclflip;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Installs each app's hooks in that app's main process. */
public class Entry implements IXposedHookLoadPackage {

    static final String TAG = "TclFlip: ";

    private static final String LAUNCHER = "com.offlineinc.dumbdownlauncher";
    private static final String SETTINGS = "com.android.settings";
    private static final String SYSTEMUI = "com.android.systemui";
    private static final String CHROMIUM = "org.chromium.chrome";

    private interface Installer {
        void install(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable;
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!lpparam.packageName.equals(lpparam.processName)) {
            return;
        }
        switch (lpparam.packageName) {
            case LAUNCHER:
                install("app visibility", UnhideHook::install, lpparam);
                install("backend filter", BackendFilter::install, lpparam);
                break;
            case SETTINGS:
                install("Settings light mode", LightModeHook::install, lpparam);
                break;
            case SYSTEMUI:
                install("battery-full notification", BatteryFullHook::install, lpparam);
                break;
            case CHROMIUM:
                install("browser theme", BrowserThemeHook::install, lpparam);
                break;
            default:
                break;
        }
    }

    private static void install(String name, Installer installer, XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            installer.install(lpparam);
        } catch (Throwable t) {
            XposedBridge.log(TAG + name + " failed: " + t);
        }
    }
}
