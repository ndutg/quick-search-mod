import sys

ROOT = "app/src/main/"
J = ROOT + "java/com/tk/quicksearch/"
M = "com.tk.quicksearch.mod.ModLiveWallpaperCapture"
TAG = " // mod: live wallpaper capture (Patch "
failed = []

def edit(path, tag, anchor, new_text, done_marker=None):
    s = open(path, encoding="utf-8").read()
    marker = done_marker or ("(Patch " + tag + ")")
    if marker in s:
        print(tag + " already applied")
        return
    n = s.count(anchor)
    if n != 1:
        print(tag + " FAILED: anchor count = " + str(n))
        failed.append(tag)
        return
    open(path, "w", encoding="utf-8").write(s.replace(anchor, new_text))
    print(tag + " applied")

wu = J + "shared/util/WallpaperUtils.kt"
a = "decodeSubsampledSystemWallpaperFile(wallpaperManager, divisor, maxDimension)?.let { return it }"
edit(wu, "13a", a, M + ".loadBitmap(context, divisor, maxDimension)?.let { return it }" + TAG + "13a)\n            " + a)

a = "fun isLiveWallpaperActive(context: Context): Boolean {"
edit(wu, "13b", a, a + "\n        if (" + M + ".isEnabled(context)) return false" + TAG + "13b)")

svc = J + "search/searchScreen/LockScreenAccessibilityService.kt"
a = 'runFeature("App Lock") { AppLockLaunchWatcher.attach(this) { updateWindowEventSubscription() } }'
edit(svc, "13c", a, a + '\n        runFeature("Live capture") { ' + M + '.attach(this) { updateWindowEventSubscription() } }' + TAG + "13c)")

a = "val active = SpeedBumpLaunchWatcher.isActive || AppLockLaunchWatcher.isActive"
edit(svc, "13d", a, a + " || " + M + ".isActive" + TAG + "13d)")

a = "if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {"
edit(svc, "13e", a, a + '\n            runFeature("Live capture") { ' + M + '.onWindowStateChanged(this, event) }' + TAG + "13e)")

a = "AppLockLaunchWatcher.detach()"
edit(svc, "13f", a, a + "\n        " + M + ".detach()" + TAG + "13f)")

xml = ROOT + "res/xml/lock_screen_accessibility_service.xml"
a = 'android:canRetrieveWindowContent="false"'
edit(xml, "13g", a, a + '\n    android:canTakeScreenshot="true"', done_marker="canTakeScreenshot")

man = ROOT + "AndroidManifest.xml"
block = """        <!-- mod: live wallpaper capture (Patch 13h) -->
        <activity
            android:name="com.tk.quicksearch.mod.ModLiveCaptureActivity"
            android:exported="true"
            android:excludeFromRecents="true"
            android:label="QS Live Wallpaper"
            android:taskAffinity="com.tk.quicksearch.modlivecapture"
            android:theme="@android:style/Theme.DeviceDefault.DayNight">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    """
edit(man, "13h", "</application>", block + "</application>", done_marker="ModLiveCaptureActivity")

BLOCK_13J = """        <!-- mod: live wallpaper capture tile (Patch 13j) -->
        <service
            android:name="com.tk.quicksearch.mod.ModLiveCaptureTile"
            android:exported="true"
            android:icon="@android:drawable/ic_menu_gallery"
            android:label="Live wallpaper capture"
            android:permission="android.permission.BIND_QUICK_SETTINGS_TILE">
            <intent-filter>
                <action android:name="android.service.quicksettings.action.QS_TILE" />
            </intent-filter>
        </service>
        <activity-alias
            android:name="com.tk.quicksearch.mod.ModLiveCapturePrefs"
            android:exported="true"
            android:targetActivity="com.tk.quicksearch.mod.ModLiveCaptureActivity">
            <intent-filter>
                <action android:name="android.service.quicksettings.action.QS_TILE_PREFERENCES" />
            </intent-filter>
        </activity-alias>
    """
edit(man, "13j", "</application>", BLOCK_13J + "</application>", done_marker="ModLiveCaptureTile")

sys.exit(1 if failed else 0)
