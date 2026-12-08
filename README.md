# Messenger split layout for Android tablets

A small mod that makes Facebook Messenger show the chat list and the open
conversation side by side on a tablet, in both landscape and portrait. It also
fixes the call screen's distorted profile picture on wide screens.

Built and tested against Messenger 589.0.0.118.98 on a Xiaomi tablet
(HyperOS 4, Android 17), without root.

## How it works

- Messenger's main screen is a stack of full-screen layers. The first is the
  chat list and the last is the open conversation; Messenger hides the list
  whenever a conversation opens.
- `SplitMod.java` narrows the list layer to about a third of the width, moves
  the conversation layer to the right of it, and keeps the list visible. It
  only does this when the window is at least 700dp wide.
- On the call screen it stacks the profile picture, name and timer vertically
  and centres them, and removes the margins that made the picture's round mask
  land off-centre.
- `remod.sh` injects the add-on: it adds one hook to Messenger's `MainActivity`
  (`onWindowFocusChanged` calls `SplitMod.attach`), adds the compiled add-on as
  an extra dex file, re-signs the APK and installs it over adb.

The add-on finds views by their position and class names, not by
version-specific resource ids, so it should survive Messenger updates unless
the screen structure changes. The script stops with a message if a step fails.

## Use

Requirements on the computer: `adb`, `apktool`, a JDK, and Android build-tools
plus a platform (`android.jar`). The script looks for the Android SDK under
`/opt/homebrew/share/android-commandlinetools`; set `ANDROID_SDK` to override.

Get an official Messenger APK yourself (none is included here), plug in the
tablet with USB debugging on, keep it unlocked, then:

```bash
./remod.sh /path/to/official-messenger.apk
```

Other inputs: a folder of split APKs, or `--from-device` to pull the official
app installed on the tablet. Flags: `--no-install` builds only; `--replace`
uninstalls the installed Messenger first (you will have to log in again).
Only the single-APK path has been tested.

The first run creates `mod.jks`, your signing key. Keep it next to the script
and back it up: a later build only installs over the mod, keeping your login,
if it is signed with the same key. It is deliberately not in this repository.

## Caveats

- A modified Messenger is against Meta's terms of use. Use at your own risk.
- The Play Store cannot update the modded app; re-run the script on each new
  official APK.
- The official app must be uninstalled before the first modded install,
  because the signatures differ.
- Untested: video calls, group calls, and calls answered while Messenger was
  fully closed (the call fix starts once the main screen has been opened).
