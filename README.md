# PureWave

PureWave applies available Android audio effects to the device output mix. Effect support and routing can vary by Android version and device manufacturer, so results may differ between devices.

## Controls

- **Boost level:** Choose up to +7 dB on wired, USB and Bluetooth outputs. The built-in speaker, HDMI and unconfirmed outputs are capped at +5 dB.
- **Crystal EQ:** Applies an output-specific tone profile when `DynamicsProcessing` is available. The service falls back to loudness boost only when the EQ effect cannot be used.
- **Sound enhancement:** Starts or stops the foreground service. Its ongoing notification shows the current status and provides boost adjustment and turn-off actions.
- **Original / Enhanced:** Bypass or re-enable processing while keeping the selected boost setting.
- **Audio output:** Shows the detected route and saves a separate boost for each output category. On a confirmed built-in speaker, boost above +2 dB gradually trims the four lowest bands to reduce bass demand while keeping the vocal range intact.

## Use

1. Open PureWave. Sound enhancement starts enabled on a new installation.
2. Select a boost level with the dial, slider, or presets.
3. Allow notifications if you want quick controls.
4. To bypass processing, select **Original** or turn off **Sound enhancement**.

Loud playback can damage hearing. Start at a low boost level.

## Android TV

Open PureWave once and leave **Sound enhancement** on. PureWave requests a background restart after the TV boots or the app updates. Waking from standby triggers an output and effect check. **Original**, automatic USB bypass and saved boost levels are preserved. Turning enhancement off keeps it off across restarts. Phones do not start the service at boot.

The TV can still enter standby. PureWave does not hold a wake lock or run while power is off. With fixed system volume, the EQ uses its normal curve because the actual listening level is set externally. Audio passthrough and some device mixers can bypass Android effects.

If Android blocks startup or you force-stop PureWave, reopen the app to resume. Some TVs also require allowing background activity or auto-start in device settings.

## USB audio and bit-perfect playback

Keep playing music in your usual app. Choose **Original** to bypass PureWave effects on any output, or turn on **Auto bypass on USB** to do this automatically with **Sound enhancement** enabled. Automatic bypass starts off.

When Android reports USB as a media output, PureWave releases Crystal EQ, its limiter and loudness boost. The dial shows your saved boost. Switching away from USB or disabling automatic bypass restores the mode you previously selected.

On Android 12L and earlier, or when Android cannot report the media route, a USB audio connection triggers bypass for all outputs. Unplug the device or turn off automatic bypass to restore your previous mode.

On Android 14 and later, PureWave checks whether Android offers a bit-perfect mixer mode for the reported USB output. Enable bit-perfect playback in the app playing the music if available. PureWave cannot request it on another app’s behalf or verify the samples reaching the DAC.

## Build and run

The foreground service applies user-controlled output effects while other apps play audio. For Google Play distribution, declare the `specialUse` foreground service and its purpose in Play Console for review.

Open the project in Android Studio and run the `app` configuration on a device or emulator. Release builds are unsigned by default. Use Android Studio’s Generate Signed Bundle or APK wizard with your release key for distribution.
