# PureWave

PureWave applies available Android audio effects to the device output mix. Effect support and routing can vary by Android version and device manufacturer, so results may differ between devices.

## Controls

- **Boost level:** Choose 0–7 dB, with presets at +1, +3, +5, and +7 dB. The phone speaker is capped at +5 dB.
- **Crystal EQ:** Applies an output-specific tone profile when `DynamicsProcessing` is available. The service falls back to loudness boost only when the EQ effect cannot be used.
- **Sound enhancement:** Starts or stops the foreground service. Its ongoing notification shows the current status and provides boost adjustment and turn-off actions.
- **Original / Enhanced:** Bypass or re-enable processing while keeping the selected boost setting.
- **Audio output:** Shows the detected speaker, Bluetooth, or wired/USB route. Each route saves its own boost level.

## Use

1. Open PureWave. Sound enhancement starts enabled on a new installation.
2. Select a boost level with the dial, slider, or presets.
3. Allow notifications if you want quick controls.
4. To bypass processing, select **Original** or turn off **Sound enhancement**.

Loud playback can damage hearing. Start at a low boost level.

## USB audio and bit-perfect playback

Keep playing music in your usual app. Choose **Original** to bypass PureWave effects on any output, or turn on **Auto bypass on USB** to do this automatically with **Sound enhancement** enabled. Automatic bypass starts off.

When Android reports USB as a media output, PureWave releases Crystal EQ, its limiter and loudness boost. The dial shows your saved boost. Switching away from USB or disabling automatic bypass restores the mode you previously selected.

On Android 12L and earlier, or when Android cannot report the media route, a USB audio connection triggers bypass for all outputs. Unplug the device or turn off automatic bypass to restore your previous mode.

On Android 14 and later, PureWave checks whether Android offers a bit-perfect mixer mode for the reported USB output. Enable bit-perfect playback in the app playing the music if available. PureWave cannot request it on another app’s behalf or verify the samples reaching the DAC.

## Build and run

Open the project in Android Studio and run the `app` configuration on a device or emulator. Release builds are unsigned by default. Use Android Studio’s Generate Signed Bundle or APK wizard with your release key for distribution.
