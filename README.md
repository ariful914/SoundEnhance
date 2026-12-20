# PureWave

PureWave applies available Android audio effects to the device output mix. Effect support and routing can vary by Android version and device manufacturer, so results may differ between devices.

## Controls

- **Boost level:** Choose 0–7 dB, with presets at +1, +3, +5, and +7 dB. The phone speaker is capped at +5 dB.
- **Crystal EQ:** Applies an output-specific tone profile when `DynamicsProcessing` is available. The service falls back to loudness boost only when the EQ effect cannot be used.
- **Sound enhancement:** Starts or stops the foreground service. Its ongoing notification shows the current status and provides boost adjustment and turn-off actions.
- **Original / Enhanced:** Bypass or re-enable processing while keeping the selected boost setting.
- **Audio output:** Shows the detected speaker, Bluetooth, or wired/USB route. Each route saves its own boost level.

## Use

1. Open PureWave. Enhancement starts off on a new installation.
2. Select a boost level with the dial, slider, or presets.
3. Turn on **Sound enhancement**. Allow notifications if you want quick controls.
4. Turn it off in the app or use **Turn off** in the notification.

Loud playback can damage hearing. Start at a low boost level.

## Build and run

Open the project in Android Studio and run the `app` configuration on a device or emulator. Release builds are unsigned by default. Use Android Studio’s Generate Signed Bundle or APK wizard with your release key for distribution.
