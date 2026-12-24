# AXML Studio ⚡

**Android binary XML editor for Android** — open an APK (or raw `AndroidManifest.xml`), decompile AXML to readable text XML, edit it, and compile it back to binary AXML. Built with Gradle, zero external dependencies.

A lightweight mobile companion to [XMLForge](https://github.com/DEXTOKS-5/XMLForge).

---

## Features

- **📂 Open APK or XML**
  - `.apk` → extracts `AndroidManifest.xml` and decodes binary AXML
  - raw binary `AndroidManifest.xml` (AXML) → decodes to text XML
  - plain text XML → loads straight into the editor
- **✏️ Edit** — scrollable monospace XML editor with **full syntax highlighting** (custom state-machine lexer + span engine): tags orange, attribute names purple, attribute values green, numbers blue, comments gray, strings cyan
- **⚙ Compile → AXML** — custom AXML encoder builds binary XML:
  - UTF-8 string pool
  - resource map with real Android attribute IDs (1551 attrs from API 36)
  - namespace chunks, start/end element chunks, typed values
- **💾 Save text XML / save compiled AXML** via Storage Access Framework
- **Auto-completion** — type `<` to get a popup list of common Android/XML tags (manifest, application, activity, uses-permission, LinearLayout, TextView...) and insert with one tap
- **📋 Copy XML** to clipboard
- **📦 Replace in APK + Sign** — after opening an APK and editing its manifest, one tap rebuilds the APK with the new compiled `AndroidManifest.xml`, strips old signatures and signs it (v1 + v2 + v3) using the bundled test key (`assets/dextoks_signing.p12`, CN=DexToks)
- **resources.arsc resolution** — opening an APK also parses its `resources.arsc`; named references like `@string/app_name` / `@mipmap/ic_launcher` decode as names and compile back to the correct resource IDs
- **Neon dark UI** — custom gradient background, cyan/magenta accents, neon-bordered editor, live status bar
- **Large files supported**
  - Streaming SAX encoder: two-pass parse, element chunks written to a temp file, final AXML streamed to the output stream (no whole-output byte array in memory)
  - Streaming decoder: writes text XML directly with a tag stack (no DOM tree in memory)
  - All I/O and processing runs on a background executor (UI stays responsive, buttons disabled while busy)

## How it works

| Component | Role |
|---|---|
| `AxmlDecoder` | Parses binary AXML chunks (string pool, resource map, namespaces, elements, typed attributes) → readable text XML |
| `AxmlEncoder` | Parses text XML (DOM) → emits binary AXML (StringPool + ResourceMap + namespaces + elements) |
| `AttrIds` | Loads `assets/android_attrs.txt` (Android framework attribute name → resource ID map) |
| `MainActivity` | UI + file open/save flow (SAF), no runtime permissions needed |

## Performance notes

Tested on a 1.2 MB text XML with 20,000 elements:

- encode: ~2.6 MB AXML, no DOM tree in memory
- decode: streaming, output text built in a single pass
- the encoder reserves only the android attributes actually used in the document

## Limitations

- The APK signing key is a bundled test key (CN=DexToks) for convenience — use your own key for production apps.
- Named references (`@string/app_name`) need `resources.arsc` — they resolve automatically when you open an APK. Standalone XML files only keep hex references (`@0x7f...`).
- Compiles a standalone `AndroidManifest.xml`. Replacing it inside an APK and re-signing is not part of this app (use MT Manager / apksigner).

## Build

### Android Studio
Open the project folder, let Gradle sync, then Run.

### Termux (aarch64)

Requirements: JDK 17+, Gradle 9.x, Android SDK (platforms;android-36, build-tools;36.1.0 with aarch64 aapt2).

```bash
export ANDROID_HOME=$HOME/android/sdk
gradle :app:assembleDebug
```
`gradle.properties` uses `android.aapt2FromMavenOverride` pointing to the local `aapt2` binary (Termux needs the native aarch64 build).

## Project layout

```
app/src/main/java/com/dextoks/axmlstudio/
├── AxmlDecoder.java      binary AXML → text XML
├── AxmlEncoder.java      text XML → binary AXML
├── AttrIds.java          android attr name → id map loader
└── MainActivity.java     neon UI + file operations
app/src/main/assets/android_attrs.txt
app/src/main/res/         layouts, neon drawables, colors
```

## License

[MIT](LICENSE) © DexToks
