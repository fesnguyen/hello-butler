# Hello Butler V2 Android

Open `client_v2` in Android Studio as a separate project. Install a compatible JDK (17 or newer), Android SDK Platform 35, the Android SDK Build-Tools requested by Gradle, and Platform-Tools for ADB. The app ID is `com.hellobutler.v2`, so this app can be installed alongside V1.

## Build and install

Run these PowerShell commands from `client_v2` while an emulator is running:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
.\gradlew.bat :app:installDebug
```

Start the V2 backend using the [backend instructions](../backend_v2/README.md). The debug app defaults to `http://10.0.2.2:8003/` for the Android Emulator. For a USB-connected device with debugging enabled, forward the port and override the URL for that build:

```powershell
adb reverse tcp:8003 tcp:8003
.\gradlew.bat :app:installDebug "-PBACKEND_BASE_URL=http://127.0.0.1:8003/"
```

Launch **Hello Butler V2** and tap **Check backend**. Confirm the connected state, stop the backend, and check that the app shows a connection error and offers **Retry**. Restart the backend and confirm **Retry** succeeds.

Cleartext HTTP is enabled in the debug manifest for local development. Configure an HTTPS `BACKEND_BASE_URL` for release builds.
