# LAN Bot Lab — v0.2.2

Experimental Android diagnostics for a classic local multiplayer game.
No root, internet permission, game modifications or autonomous inputs.

## Diagnostics

* Select the installed game, enable the optional accessibility diagnostic,
  explicitly grant Android screen capture and open a consenting private
  practice match.
* Vision now runs even if the HUD shape check fails. Cyan corners identify
  strict candidate name-and-health markers; amber corners are unconfirmed
  probes (HUD not recognized, estimated zero HP or relaxed color rules).
  Neither color proves the marker is an opponent. The overlay includes
  HUD border match count, red-run count, candidate count and analysis time.
* Capture is at most 1280 px on its long edge; the bounded background worker
  analyzes up to eight frames per second, in memory only. Stop the capture
  before viewing sensitive content.
* Calibrate four points: left joystick center, intended full-deflection point,
  right joystick center, intended full-deflection point. Move, Aim and Both
  hold are finite MANUAL tests: 110 ms deflection then 1500 ms stationary hold
  via Android's continued-stroke API. They do not target detected players.
* If delivery succeeds but the game does not respond, report the game response
  rather than treating gesture callbacks as proof of success.

No autonomous player, trained detection model, team classification, self
tracking, aiming policy or terrain navigation is implemented. False positives
and missed markers are possible, especially with different maps, overlays,
players, colors, zoom levels and nearly empty health bars.

## Android build

Use JDK 17, Gradle 8.13, Android SDK 36 and Android Gradle plugin 8.13.2.
The repository-level GitHub Actions workflow builds on relevant pushes and
retains manual dispatch. It runs the pure-Java smoke tests before building:

```sh
bash tools/vision-smoke.sh
gradle :app:assembleDebug --no-daemon
```

The debug APK is generated at app/build/outputs/apk/debug/app-debug.apk.
The GitHub-hosted debug signing key can change between builds: if Android
rejects an update, uninstall only LAN Bot Lab, then install the new APK.
No signing keys or game assets are committed.

See V021-TOUCH-TEST.md for held-input calibration troubleshooting.
