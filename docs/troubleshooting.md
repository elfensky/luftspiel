# Troubleshooting

These two problems look like faults of Luftspiel, but their cause is the Mac or the TV. The descriptions and the commands were reported by users of [android-airplay-server](https://github.com/jqssun/android-airplay-server). They are not tested here.

## Mirroring from a Mac looks blurry

**Cause (reported by a user, not tested here):** macOS limits screen mirroring over AirPlay to 8 Mbit/s. The limit is the same for every receiver. It was seen with macOS 27.0.1.

**What helps:** a hidden macOS setting changes the limit. This command, in the Terminal app of the Mac, sets it to 20 Mbit/s. It asks for the password of an administrator:

```bash
sudo defaults write /Library/Preferences/com.apple.coremedia wirelessdisplay_bitrate -int 20000000
```

Then stop the mirroring and start it again.

**Undo:**

```bash
sudo defaults delete /Library/Preferences/com.apple.coremedia wirelessdisplay_bitrate
```

Know this first:

- Apple does not document this setting. A macOS update can end its effect.
- The value is fixed. On weak Wi-Fi, a high value can cause dropped pictures. Then use a lower value, or undo the command.
- It applies to screen mirroring from this Mac to every AirPlay receiver.

Source: [issue 93](https://github.com/jqssun/android-airplay-server/issues/93), by LordHayne.

## A TCL TV is in the list, but the connection never finishes

**Cause (reported by a user, not tested here):** the system of the TV stops the app about 20 seconds after the app leaves the screen. The TV stays in the list of the iPhone, but the app cannot answer. The system also blocks the start of the app after the TV starts. It was seen on a TCL 40S5400A with Android TV 11.

**Without a command:** open Luftspiel on the TV before you connect.

**With ADB:** the commands below need a computer with [ADB](https://developer.android.com/tools/adb) and the USB or network debugging of the TV.

1. Let the app start after the TV starts:

   ```bash
   adb shell appops set ren.lav.luftspiel APP_AUTO_START allow
   ```

   Undo:

   ```bash
   adb shell appops set ren.lav.luftspiel APP_AUTO_START default
   ```

2. Stop the TV from freezing apps in the background. **This turns off a function of the whole TV, for every app, and it stays off after a restart.** Other apps can then use more memory and power in the background.

   ```bash
   adb shell dumpsys activity freeze-switch freeze-off
   ```

   Undo:

   ```bash
   adb shell dumpsys activity freeze-switch freeze-on
   ```

Source: [issue 97](https://github.com/jqssun/android-airplay-server/issues/97), by bzumik1. The undo command of step 1 is the usual one of Android and is not from the report.

If you hear the sound but the picture does not open, see [the permission to open for a sender](../README.md#open-for-a-sender).
