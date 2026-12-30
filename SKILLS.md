# DroidShow — Project Skills & Build Knowledge

This file captures practical knowledge learned while building and maintaining DroidShow.

## 1) Product and UX skills
- **Core user flow**: DroidShow is an Android archive image viewer/slideshow app: open an archive (ZIP/RAR/7Z + comic variants), list image entries, decode and display pages, then auto-advance via slideshow controls.
- **Immersive viewing**: Full-screen behavior hides system bars and uses transient swipe behavior so media stays front-and-center.
- **Settings that matter**:
  - Slideshow interval is clamped to a safe range (`1..30` seconds).
  - Display mode toggles between **sequential** and **random traversal**.
- **Resilient status text**: UI status combines current position, total images, resolved archive display name, and any current error.

## 2) Android platform integration skills
- **Intent intake strategy**:
  - Handle launch and `ACTION_VIEW` intents.
  - Support both MIME-based filters and extension fallbacks for providers that mislabel MIME type.
  - Include `content://` and compatibility `file://` extension filters for common archive/comic extensions. They need `android:host`, otherwise Android ignores the path, and `pathPattern` for Android 11 and older.
- **Storage permission edge cases**:
  - `content://` URIs generally work with persisted URI grants.
  - Legacy `file://` handling requires `READ_EXTERNAL_STORAGE` on older SDKs (up to API 32 in this app logic).
- **Saving the current image**:
  - Copy the bytes from the archive, never the bitmap on screen, which may be scaled down.
  - `ImageExporter` writes to `Download/Showlio` through `MediaStore`, which needs no permission. Android 9 and older write the file directly and need `WRITE_EXTERNAL_STORAGE`.
  - Desktop asks where to save.
- **Persistable URI permissions**:
  - Only call `takePersistableUriPermission` when persistable grant flags are present.
  - Use `runCatching` around grant persistence because providers can vary.
- **Insets/cutout safety**:
  - Use a policy layer for computing safe top inset from both system bars and cutout values.

## 3) Architecture and state-management skills
- **MVVM with policy extraction**:
  - Keep `MainActivity` focused on view binding and rendering.
  - Move decision logic into policy helpers (`MainActivityRenderPolicy`, `MainActivityInsetsPolicy`, `ViewerStatePolicy`, `ViewerTraversal`).
  - This keeps business logic unit-testable without full UI harnesses.
- **Code shared with the desktop app** (despite the `desktopApp-` names, the Android app uses these modules too):
  - `desktopApp-archive`: archive readers, type detection, entry filtering and sorting, and the reasons a read can fail (`ArchiveFailure`).
  - `desktopApp-policy`: viewer rules and slideshow order.
  - Each app keeps only what is specific to it: Android opens links through `ArchiveReaderFactory` and `ArchiveTempCache`, desktop opens paths through `DesktopArchiveReaderFactory`, and each has its own message texts.
- **Settings persistence**: slideshow interval, display order and autoplay are kept in `SharedPreferences` (`ViewerSettingsStore`) so they survive closing the app. They are read synchronously because autoplay must be known when an archive finishes loading.
- **State restoration**:
  - Persist key playback/viewer values in `SavedStateHandle` (archive URI, current index, playing flag, interval, display mode).
  - Rehydrate in `init` and conditionally reload archive when URI exists.
- **Reader lifecycle management**:
  - Maintain a single active archive reader keyed by URI.
  - Close and recreate only when archive changes.
  - Always close readers in `onCleared` and on load failures.

## 4) Archive handling skills
- **Type resolution must be redundant**:
  - Detect by the first bytes of the file (`ArchiveSignature`); fall back to MIME type and filename extension.
  - Build multiple filename candidates: `DISPLAY_NAME`, URI segment, decoded URI suffix, and `DocumentsContract` document ID suffix.
- **Supported archive families**:
  - ZIP/CBZ via commons-compress ZIP flows.
  - RAR/CBR via Junrar.
  - 7Z/CB7 via commons-compress + XZ dependency.
- **Solid RAR and 7z archives**:
  - A page can only be unpacked after all pages before it. `SolidEntryReader` keeps the archive open and saves the pages it passes in one temporary file (`EntrySpool`), so each page is unpacked once in any order.
  - Closing a reader must not wait for unpacking in progress, because Android closes readers on the main thread.
- **Error mapping discipline**:
  - Classify exceptions with `ArchiveFailure`, then map each reason to a user-facing string resource:
    - Unsupported archive type
    - Password-protected archive
    - Unsupported RAR implementation/runtime issue
    - Permission/security failures
    - Corrupt/archive IO failures
    - Generic open failure fallback

## 5) Image listing and ordering skills
- **Entry filtering**:
  - Accept known image extensions (jpg/jpeg/png/webp/gif/bmp/avif/heif/heic).
- **Natural sorting**:
  - Use comparator logic that compares numeric path segments by magnitude (not plain lexicographic order), preserving comic/page sequencing (e.g., `2` before `10`).
- **Random mode correctness**:
  - `ViewerTraversal` shows every image once per round and remembers all rounds, so going back and forward repeats the same images.
  - The whole sequence follows from a seed. Only the seed, the first image and the position are saved, so it also survives a restart.
  - The position moves only when an image is really shown; one whose loading was interrupted is returned again.

## 6) Slideshow engine skills
- **Loop behavior**:
  - Playback loop shows next image then delays by current interval.
  - Interval changes while playing should restart loop cleanly.
- **Mode-specific navigation**:
  - Sequential: wraparound modulo count.
  - Random: cycle through shuffled order; rebuild between rounds.
- **Single steps**:
  - Back and forward work only while paused (`ViewerStatePolicy.canStep`). Back is not available at the start of a random sequence.
- **Playback safety**:
  - Stop loop when no entries exist or when changing archive during playback.
  - Suspend the loop while the activity is stopped, and keep the screen on only while playing.

## 7) Test strategy skills
- **Unit-first with policy classes**:
  - Add isolated tests for index selection, state policies, render policies, insets policy, intent compatibility, and archive resolution.
- **Robolectric for Activity behavior**:
  - Use Robolectric where Android resources/lifecycle behavior is required.
- **Regression focus areas**:
  - Random traversal invariants and edge cases.
  - Archive type fallback behavior (mislabelled MIME or missing MIME).
  - Settings dialog defaults, clamping, and mode persistence.

## 8) Build/CI environment skills
- **Offline-friendly Gradle workflow**:
  - Repository includes scripts to pre-seed wrapper distribution cache and run offline integration checks.
  - In restricted environments, ensure wrapper distribution ZIP is present in `~/.gradle/wrapper/dists/...` before invoking Gradle wrapper.
- **Wrapper expectations**:
  - Wrapper JAR must exist and contain `GradleWrapperMain`.
  - Integration script runs `./gradlew --offline --no-daemon <task>` to enforce deterministic/no-download runs.

## 9) Implementation conventions that worked well
- Prefer small pure helper objects for branching logic.
- Keep user-visible errors in resources, not inline strings.
- Avoid duplicate archive loads by gating `loadArchiveIfNeeded` with URI/loading-state policy.
- Keep long-lived resources (`ArchiveReader`) explicit and closeable.
- Favor defensive parsing (`runCatching`, null-safe fallbacks) around content-provider metadata.

## 10) Known extension points for future work
- Add explicit zoom/pan gestures and page scrubber.
- Add cached bitmap decode/downsampling for large pages.
- Expand archive/password handling and better RAR feature detection.
- Introduce instrumentation tests for real provider URI scenarios.
