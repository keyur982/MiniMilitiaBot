# v0.2.1 — fixed joystick diagnostics

The v0.2 user observed a small joystick deflection but no character movement
or shooting after the Both button. This invalidates the earlier assumption
that the game accepted the control input. Touch delivery alone is not proof
that the game responds.

Old behavior: each joystick dragged slowly over 650 ms by 7.5% of screen
height, then released immediately. These commands were fixed directions;
the opponent detector has never driven the controller.

New behavior:
- Four-point calibration records the exact start and desired full-deflection
  endpoint for each stick. A minimum displacement of 6% and maximum of 28%
  of display height prevents accidentally tapping the center twice or using an
  unrelated part of the screen. Choose the actual outer ring.
- A 110 ms drag uses Android Accessibility's continued-stroke API to keep
  the same pointers down, then a 1500 ms zero-length continuation holds the
  joystick endpoints and releases both.
- Move, Aim and Both hold are separate finite manual tests. There is no
  recurring input or automatic target selection. Stop prevents subsequent
  test stages; the already dispatched final hold can finish in 1.5 seconds.
  If a continuation fails, the app attempts a release and reports failure.
- Vision is unchanged from v0.2. This is an input diagnostic, not an AI
  player. Android delivery completion does not prove game-level success.

## Android test
1. Build the source ZIP through the same previously successful workflow by
   changing its extraction command to:
   `unzip -o LAN-Bot-Lab-Android-source-v0.2.1.zip`
2. Install the generated debug APK. If the signing key differs, uninstall
   only LAN Bot Lab first. Select game and enable the app's permissions again.
3. Open an agreed private practice match where the character is alive, has
   space to move, and has a loaded in-game weapon. Disable Vision temporarily
   if you want to isolate touch issues.
4. Tap Calibrate while the sticks are at their resting centers:
   - left joystick CENTER
   - left joystick FULL DEFLECTION, e.g. its right outer rim
   - right joystick CENTER
   - right joystick FULL DEFLECTION, e.g. its left outer rim
5. Tap Move. Observe whether the character moves continuously for ~1.5 s.
6. Tap Aim. Observe whether the character aims/fires and ammo changes.
7. Tap Both hold. Observe whether movement and aim occur at the same time.
8. Re-enable Vision and repeat if the controls work. Tap Stop when done.

If dragging works without a character response, record a short clip of the
test with the overlay visible. Also check if manual aim with the same direction
and a loaded weapon actually fires. Do not assume that the hold implementation
works until it is tested. The Android SDK was unavailable in the authoring
environment, so the APK build and runtime behavior are unverified.

All existing v0.2 vision features and limitations remain. The four-point
touch calibration replaces the old two-point procedure in README.md.
