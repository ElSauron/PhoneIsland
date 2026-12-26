# PhoneIsland

Android Dynamic Island-style overlay and temporary file shelf.

## Current MVP
- Floating black island overlay (requires Android's "Display over other apps" permission).
- Tap to expand/collapse; drag to reposition.
- Share files from another app to PhoneIsland; files are copied into app-private storage.
- View, share, and delete saved files from the app.

## Build
Open with Android Studio or run `gradle assembleDebug` with Gradle 8.9 and JDK 17.
APK: `app/build/outputs/apk/debug/app-debug.apk`

## Android limitation
Android 10+ restricts background clipboard access. PhoneIsland does not silently monitor the clipboard. Cross-app drag-and-drop also depends on the destination app supporting Android drag/drop; the current reliable transfer path is Android Sharesheet.
