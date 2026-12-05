# Haven OS roadmap

The next product milestone is a bootable Haven TV operating system. Use AOSP as the platform and package Haven as the default home experience. Start in a virtual test target, then move to one supported physical board with documented recovery and a vendor-supported board package. The current Haven APKs are the application layer.

## From launcher to TV platform

1. Build a reproducible AOSP image that boots to Haven in Cuttlefish. Define the first-run remote workflow, accessibility, network setup and recovery UI. Keep playback and recommendations in app-level processes.
2. Bring up one supported board. Verify the bootloader, kernel and vendor HALs, hardware video decode, audio, HDMI-CEC, Bluetooth remote, suspend and wake. Integrated TVs also need panel, tuner and input support from the manufacturer. Treat the current Mi TV as an APK test device until a supported upgrade and recovery path exists.
3. Package Home, Home Switch, Apex and the receiver with reviewed permissions and SELinux rules. Sign release images with dedicated keys. Exercise Verified Boot, OTA updates, rollback and factory reset before anyone flashes a device they rely on.
4. Validate the target Android Television Compatibility Definition with CTS and use VTS for the vendor interfaces. Plan Google services and commercial streaming or DRM approval as separate work with hardware and licensing partners. Verify casting and platform playback against supported senders and sources.
5. Use Apex and device traces for startup, D-pad response, dropped frames, memory and playback start time. Test power loss during an update and demonstrate recovery before a hardware beta.

- [AOSP Cuttlefish](https://source.android.com/docs/devices/cuttlefish)
- [Android Compatibility Program](https://source.android.com/docs/compatibility/overview)
- [Android Vendor Test Suite](https://source.android.com/docs/core/tests/vts)
- [Android Verified Boot](https://source.android.com/docs/security/features/verifiedboot)
- [Virtual A/B updates](https://source.android.com/docs/core/ota/virtual_ab)
