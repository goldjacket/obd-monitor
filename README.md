# OBD Monitor

A personal Android app that watches your car through a Bluetooth LE OBD-II adapter and warns you out loud when something looks wrong.

- **Starts by itself** when your phone connects to the car's Bluetooth. Android Auto always uses Bluetooth, wired or wireless. It stops when the car disconnects.
- **Runs in the background** as a foreground service, so it keeps going with the screen off. It reconnects if the adapter drops.
- **Speaks warnings** through the car speakers (it lowers your music while it talks) and posts a notification.
- **Android Auto screen** with live values, current warnings and trouble codes.

## What it watches

| Check | Default warning |
|---|---|
| Coolant temperature | Warning at 105 °C. Overheating alarm at 112 °C, repeated every 2 min |
| Oil temperature (if your car reports it) | 130 °C |
| Charging voltage, engine running | Below 12.8 V for 30 s (alternator not charging) |
| Overcharging | Above 15.2 V |
| Battery, engine off | Below 11.8 V |
| Fuel level | 10 % |
| RPM | 6500 rpm |
| Long-term fuel trim, banks 1 and 2 | ±20 % for 1 min (running lean or rich) |
| Intake air temperature | 75 °C |
| Check engine light | Spoken the moment it comes on |
| Trouble codes (stored and pending) | Checked every minute. Each new code is read out with its meaning |
| Adapter connection | Spoken if the link drops for 30 s |

You can change every limit in the app under **Warning limits**.

## Build the app

Pick one.

**A. GitHub (no software to install)**
1. Create a new **private** repository on github.com and upload everything in this folder. Include the hidden `.github` folder.
2. Open the **Actions** tab. The "Build APK" job starts by itself and takes about 5 minutes.
3. When it finishes, open the run and download **obd-monitor-apk**. Unzip it to get `app-debug.apk`.

**B. Android Studio**
Open this folder in Android Studio, let it sync, then choose **Build > Build APK(s)**.

## Install and set up on your phone

1. Copy `app-debug.apk` to your phone and open it. Allow "install unknown apps" for your file manager or browser when Android asks.
2. Open **OBD Monitor** and allow Bluetooth ("Nearby devices") and notifications.
3. Plug in the adapter, ignition on. Tap **Choose OBD adapter** and pick it from the list.
4. Optional: tap **Choose car Bluetooth** and pick your car. If you skip this, any device that identifies as a car stereo or hands-free kit starts monitoring.
5. Tap **Let it run in the background** and allow it, so Android doesn't put the app to sleep.
6. Tap **Test voice warning** to hear what a warning sounds like.

### Show it on the Android Auto screen (optional)

Android Auto only lists apps from the Play Store unless you turn this on:
1. On the phone, open **Settings > Connected devices > Connection preferences > Android Auto**.
2. Scroll to **Version** and tap it 10 times, then accept to turn on developer settings.
3. Open the ⋮ menu > **Developer settings** and turn on **Unknown sources**.
4. Reconnect to the car. OBD Monitor now shows up in the Android Auto app launcher.

Spoken warnings and background monitoring work without this step. The step only adds the screen in the car.

## Notes

- Built for Android 12 or newer. Works with Bluetooth LE adapters (Vgate iCar Pro BLE, vLinker, Veepeak BLE+, OBDLink CX) and classic Bluetooth ELM327 adapters (pair them in the phone's Bluetooth settings first, PIN 1234 or 0000).
- Some cars don't report every value. Values your car doesn't report show "—" and never trigger warnings.
- Clearing codes turns off the check engine light and resets emissions readiness. Only clear codes after the fault is fixed.
- The adapter stays powered through the OBD port. If your car doesn't cut power to that port, unplug the adapter when parking for long periods.
