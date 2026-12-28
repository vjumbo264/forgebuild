# EverBrowse Web Capabilities Matrix (Android System WebView)

Engine: Android System WebView + `androidx.webkit:1.14.0` (multi-profile per Google account + guest mode).

Legend:
- **Native**: Handled directly by System WebView.
- **App code**: Enabled via `WebChromeClient` / `WebViewClient` / `WebSettings` / manifest permissions.
- **JS bridge**: Implemented with an origin-gated `WebViewCompat.addWebMessageListener` (never spoofing `location.origin`, never fake support).
- **Partial**: Available where the device/System WebView supports it, with graceful fallback.
- **Impossible**: Cannot be provided by Android System WebView without switching engines; exposed to sites as unsupported so nothing is faked.

| Capability | Status | Implementation & Security Rules |
| --- | --- | --- |
| Clipboard read (`navigator.clipboard.readText`) | JS bridge + App code | Origin-gated `__ebClipboard` WebMessageListener; requires secure origin (or localhost/127.0.0.1), main frame or same-origin iframe, active user gesture (`userActivation.isActive` + native touch within 5 s), and per-site `CLIPBOARD_READ` grant (session-only in guest mode). |
| Clipboard write (`navigator.clipboard.writeText`) | Native + JS bridge | Native when supported; `__ebClipboard` fallback for secure origins with active user gesture (main frame or same-origin iframe). |
| Camera (`getUserMedia({video})`) | App code | `onPermissionRequest` `RESOURCE_VIDEO_CAPTURE`, per-site `CAMERA` grant + Android `CAMERA` runtime permission with permanent-denial link to App Settings. |
| Microphone (`getUserMedia({audio})`) | App code | `onPermissionRequest` `RESOURCE_AUDIO_CAPTURE`, per-site `MICROPHONE` grant + Android `RECORD_AUDIO` runtime permission with permanent-denial link to App Settings. |
| Geolocation (`navigator.geolocation`) | App code | `onGeolocationPermissionsShowPrompt`, per-site `LOCATION` grant + Android `ACCESS_FINE_LOCATION`/`ACCESS_COARSE_LOCATION` runtime permission. |
| Protected media (DRM / EME) | App code | `onPermissionRequest` `RESOURCE_PROTECTED_MEDIA_ID`, per-site `PROTECTED_MEDIA` grant (Allow/Block, remembered for profiles, session-only in guest). |
| MIDI (`navigator.requestMIDIAccess({sysex})`) | App code | `onPermissionRequest` `RESOURCE_MIDI_SYSEX`, per-site `MIDI` grant; declares optional `android.hardware.midi` feature. |
| Notifications (`Notification` / `ServiceWorkerRegistration.showNotification`) | JS bridge + App code | Origin-gated `__ebNotify` WebMessageListener; per-site `NOTIFICATIONS` grant aligned with Android 13+ `POST_NOTIFICATIONS` runtime permission. `Notification.permission` and `navigator.permissions.query({name:'notifications'})` return `'denied'` if OS permission is missing. Own notification group per alert so taps reach the page. |
| File upload (`<input type="file">`) | App code | `onShowFileChooser` honours `MODE_OPEN_MULTIPLE` (reads all URIs from `clipData` in order, falls back to `data`), `acceptTypes` + `EXTRA_MIME_TYPES`, `capture` (image, video, audio with matching runtime permission), and `MODE_OPEN_FOLDER` (`ACTION_OPEN_DOCUMENT_TREE`). Callback always invoked exactly once (`null` on cancel). |
| Downloads (HTTP/HTTPS, `blob:`, `data:`) | App code + JS bridge | Multi-connection retry engine for HTTP/HTTPS, chunked token-gated `EverBrowseBlobBridge` for `blob:`, and `DataUrlDecoder` (base64 + percent-encoded) for `data:` URLs. |
| Fullscreen video | App code | `onShowCustomView` / `onHideCustomView` rendered in a fullscreen black overlay with system bars hidden and Back exiting fullscreen cleanly. |
| Autoplay | App code | Settings -> Browsing toggle (`mediaPlaybackRequiresUserGesture = !settings.autoplay`). |
| Picture-in-Picture (PiP) | Partial (App code) | `supportsPictureInPicture="true"`; enters PiP on `onUserLeaveHint` when fullscreen video is active and device declares `FEATURE_PICTURE_IN_PICTURE`. |
| Pop-ups / new windows (`window.open`, `target="_blank"`) | App code | `onCreateWindow` creates a `BrowserTab` using the opener's exact `profileId` before any WebView call, preserves `window.opener` and `postMessage`, defers `destroy()` from `onCloseWindow` via main handler so `postMessage` + `window.close()` never crashes. |
| JS `alert` / `confirm` / `prompt` | App code | Native Material 3 Compose dialogs (`JsDialog`) with guaranteed single `JsResult` completion. |
| HTTP authentication (401 Basic/Digest) | App code | `onReceivedHttpAuthRequest` shows a Material 3 username/password dialog (`PasswordVisualTransformation`), calling `proceed` or `cancel` safely. |
| External links (`tel:`, `mailto:`, `sms:`, `geo:`, `market:`, `intent:`, app links) | App code | `ExternalUrlPolicy` strips `component`/`selector`, adds `CATEGORY_BROWSABLE`, handles safe `http`/`https` `browser_fallback_url`, prompts user confirmation without exposing query/token strings, never crashes on unknown schemes. |
| Web Share (`navigator.share` / `canShare`) | JS bridge + App code | Origin-gated `__ebShare` WebMessageListener requiring secure origin, main frame or same-origin iframe, and user gesture; launches `ACTION_SEND` chooser (`http`/`https` URLs only). |
| Vibration (`navigator.vibrate`) | Native + Manifest | Declares `android.permission.VIBRATE`; handled natively by WebView. |
| Motion & Orientation sensors (`DeviceMotionEvent` / `DeviceOrientationEvent`) | Native | Supported natively by System WebView on secure origins where hardware sensors exist. |
| Screen Wake Lock (`navigator.wakeLock.request('screen')`) | JS bridge + App code | Origin-gated `__ebWakeLock` WebMessageListener toggles `FLAG_KEEP_SCREEN_ON` for active tab; auto-released on navigation, tab close, pause, or destroy. |
| Passkeys / WebAuthn (`navigator.credentials`) | Partial (App code) | Enabled via `WebSettingsCompat.setWebAuthenticationSupport(FOR_BROWSER)` when `WebViewFeature.WEB_AUTHENTICATION` is supported (device/Play WebView version dependent). Falls back safely without error. |
| Payment Request API (`new PaymentRequest`) | Partial (App code) | Enabled via `androidx.webkit:1.14.0` `WebSettingsCompat.setPaymentRequestEnabled(true)` with `<queries>` intents in manifest when `WebViewFeature.PAYMENT_REQUEST` is supported (System WebView 136+). |
| `navigator.permissions.query` | JS bridge | Syncs `notifications`, `clipboard-read`, `clipboard-write`, `camera`, `microphone`, `geolocation`, and `midi` with stored EverBrowse grants and Android runtime permissions. |
| Renderer crash recovery | App code | `onRenderProcessGone` returns `true`, logs sanitized diagnostic event, safely destroys dead WebView, and rebuilds tab without crashing the browser. |
| Web Push (`PushManager.subscribe` background push) | **Impossible** | Android System WebView has no FCM/push service endpoint or persistent background service worker wake-up. No fake subscription is returned; sites see Push as unsupported. |
| Screen / Tab Capture (`getDisplayMedia`) | **Impossible** | Android System WebView does not expose `MediaProjection` or `getDisplayMedia`. Sites see `getDisplayMedia` as unsupported. |
| Web Bluetooth (`navigator.bluetooth`) | **Impossible** | Not implemented in Android System WebView (Chromium strips it from WebView builds). |
| WebUSB (`navigator.usb`) | **Impossible** | Not implemented in Android System WebView. |
| WebSerial / WebHID / WebNFC | **Impossible** | Not implemented in Android System WebView. |
| File System Access API (`showOpenFilePicker` / `showDirectoryPicker` / `showSaveFilePicker`) | **Impossible** | Not implemented in Android System WebView. Standard `<input type="file">` (including multi-file and folder mode) is supported. |
| Background Sync / Periodic Background Sync | **Impossible** | System WebView does not schedule service worker wake-ups when the app process is stopped. |
| Picture-in-Picture Document API (`documentPictureInPicture`) | **Impossible** | Not implemented in Android System WebView (native video PiP is used instead). |
| Extensions / WebExtensions API | **Impossible** | Android System WebView has no extension runtime. |
| Third-party browser autofill passwords/passkeys without Credential Manager | **Partial** | Depends on Android OS Autofill service and WebView version; app does not emulate a password manager. |
