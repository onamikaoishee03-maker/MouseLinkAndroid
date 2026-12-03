# Mouse Link Android

Companion Android application for **Mouse Link Windows Desktop** — **Developed by Tuhin Islam**.

## Highlights
- **100% Wire-Compatible Protocol** with Mouse Link Windows (`45355` UDP/mDNS discovery `FLOWLINK_DISCOVERY_V1`, `45356` TLS 1.3 Control + Screen Cast, `45357` TLS 1.3 Chunked File Transfer).
- **Zero-Cloud Mutual Cryptography**: Persistent RSA-2048 identity, SHA-256 certificate fingerprint verification, RSA-PSS (`saltLength = 222` matching Python `PSS.MAX_LENGTH`) with timestamp & nonce replay defense, strictly restricted to private/link-local LAN IPs.
- **Direct USB-Ethernet/OTG Wired LAN + Wi-Fi**: Automatically detects `169.254.x.x` / `eth*` / `usb*` adapters and prefers wired LAN when connected.
- **Real-Time PC Screen Cast + Orientation Rotation**: `SCREEN_STREAM_OPEN_V2` dirty-band decoder with Portrait, Landscape (Left/Right), and Auto-Rotate sensor support without dropping the TLS stream, plus Fit/Fill & pinch-to-zoom (`1x–4x`) and Wake/PIN unlock.
- **Ergonomic Mouse Control (Direct Touch + Precision Trackpad)**:
  - **Direct Touch Mode**: Instant tap-to-click, drag mode / double-tap & slide, long-press / 2-finger tap right-click, 2-finger smooth scroll, pinch-to-zoom, and optional fingertip offset loupe.
  - **Precision Trackpad Mode**: Finger never blocks the screen; exponential acceleration curve, tactile Left/Middle/Right click buttons, dedicated right-side edge scroll strip, full IME keyboard bridge, and Windows Sign-In PIN pad (works with or without Screen Cast video).
- **Unlimited Local File & Folder Transfers + 50 MB Image Clipboard Sync**: 1 MB chunked SAF streaming with SHA-256 verification, `.part` offset resume, `Accept Once / Always Accept / Decline` dialogs, Share Sheet integration, Quick Settings tile, and `PROCESS_TEXT` support.

## Building via GitHub Actions
Push this folder to a GitHub repository and GitHub Actions (`.github/workflows/build_apk.yml`) will automatically run `./gradlew testDebugUnitTest`, run `./gradlew assembleDebug`, upload `MouseLink-Android-v2.0-debug.apk`, and publish a GitHub Release.
