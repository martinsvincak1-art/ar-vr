# HandAR, stage 1

Split screen with camera passthrough, lens pre-distortion, gyroscope head tracking,
one web window and pinch to click. Android 11 or newer.

## Build
Push to GitHub. Open Actions, then the latest "Build APK" run, and download the
`HandAR-debug-apk` artifact. Unzip it and install `app-debug.apk`.

`app/debug.keystore` is a throwaway debug key (password `android`). Never use it for a release.

## Use
- Pinch thumb and index over the window, then let go, to click.
- Pinch and move to drag or scroll.
- Tap the screen (or press the headset button) to bring the window in front of you.
