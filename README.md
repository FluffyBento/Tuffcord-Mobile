# Tuffcord Mobile

**Tuffcord Mobile** is the dedicated Android companion to [Tuffcord](https://github.com/FluffyBento/Tuffcord) — built with a **pure-Rust JNI core** and a purpose-built Android mobile shell designed to work like the Discord Mobile App while preserving **Vencord Plugins**, **Vencord Cloud Sync**, and the **ColorOS 17 Aquamorphic Liquid-Glass** theme.

## Mobile Features

- **True Discord Mobile Swipe Navigation**:
  - **Swipe Right** in chat -> slides open the Servers & Channels / DM drawer
  - **Swipe Left** -> closes drawer back into Chat, or swipes open the Members / Active Now list
  - **Tap any Channel or DM** -> opens that chat immediately with automatic drawer dismissal
  - **Pull Down from Top** -> slides open the ColorOS 17 Quick Actions sheet (Theme, Accent colors, Mic Gain Boost, Status Bar toggle, Cloud / All Settings)
- **Bottom Discord Mobile Navigation Bar**: Quick access to **Home (DMs)**, **Servers**, **Quick Actions**, and **Settings** when browsing channels; automatically hides inside chat so sending messages is never blocked.
- **Voice & Video Calls**: Full WebRTC Voice/Video calling with `RECORD_AUDIO` / `CAMERA` permissions and `AudioManager.MODE_IN_COMMUNICATION`.
- **Vencord Plugins & Cloud Sync**: Runs Vencord with native `HttpURLConnection` fetch proxying so Vencord Cloud OAuth and Settings Sync work seamlessly.

## Building

```sh
cargo ndk --manifest-path rust-core/Cargo.toml -t arm64-v8a -t armeabi-v7a -t x86_64 -o android/app/src/main/jniLibs build --release
gradle -p android assembleRelease
```
