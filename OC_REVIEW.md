# Code Review Findings: unwalled-android

**Environment**: Native Kotlin Jetpack Compose + Media3 1.5.1, compileSdk 35, Kotlin 2.0.21, AGP 8.7.3

## Analysis Summary

Reviewed all 14 Kotlin source files under `app/src/main/java/app/unwalled/`. No actual compile-time errors were found—the syntax is valid for the specified toolchain. However, several runtime crash risks and design issues were identified.

---

## Runtime Crashes / Critical Issues

### 1. PlaybackService.kt:97-98 — Unsafe singleton access in `onCreate()`
```kotlin
val lib = UnwalledApp.instance.library.state.value
applyEq(lib.eqGainsDb, lib.eqEnabled)
```
`UnwalledApp.instance` may not be initialized when `PlaybackService.onCreate()` runs, causing `UninitializedPropertyAccessException`. The `Application.onCreate()` typically runs first, but there's no guarantee if the service is created via a separate process or edge case.

**Fix**: Add null safety: `val lib = UnwalledApp.instance?.library?.state?.value ?: run { /* default/empty state */ }`

### 2. PlayerController.kt:67-81 — `future.get()` blocks main thread
```kotlin
future.addListener({
    val c = future.get()  // blocks main thread!
    controller = c
    ...
}, ContextCompat.getMainExecutor(context))
```
`future.get()` blocks the main thread until the `MediaController` is ready. Combined with the main-executor delivery, this can cause ANR (Application Not Responding) if YouTube connectivity is slow or blocked.

**Fix**: Replace `future.get()` with `future.isDone` check + `future.get()` only after confirming done, or restructure to use `addOnCompleteListener` pattern without blocking.

### 3. MainActivity.kt:28 — Unchecked cast to UnwalledApp
```kotlin
val library = (application as UnwalledApp).library
```
If the AndroidManifest doesn't have `android:name="app.unwalled.UnwalledApp"` or if a different process instantiates the activity, this throws `ClassCastException`.

**Fix**: Ensure Manifest has correct `android:name`, or use safe cast: `(application as? UnwalledApp)?.library?.state?.collectAsState()` 

### 4. Innertube.kt — Hardcoded/stale YouTube client versions
Client versions like `"19.47.53"` (Dec 2024) and `WEB_KEY` are hardcoded. YouTube's internal API changes frequently; these will cause `ResolveException` at runtime until updated.

**Fix**: Implement dynamic client discovery or update client versions/keys on each release.

### 5. Downloader.kt:59 — Unhandled `ResolveException` propagation
```kotlin
val stream = Innertube.resolveStream(track.videoId)  // no try-catch inside
```
The `download` function has an outer `try/finally` but the exception from `resolveStream` propagates uncaught to callers. While `App.kt:150-157` catches it, other callers may not.

**Fix**: Add try-catch around `Innertube.resolveStream()` with graceful fallback/error state.

### 6. Network operations — YouTube/LRCLIB API failures
All network calls (`Innertube.search()`, `Innertube.resolveStream()`, `Lrclib.fetch()`) can fail at runtime due to API changes, rate limiting, or connectivity. These are handled with try/catch but may cause UI glitches (spinners forever, missing data).

**Fix**: Add proper offline state, cached results, and user-visible error messages instead of silent failures.

---

## Design / Logic Observations

- **LibraryStore.kt:60** — `toggleFavorite` uses `filterNot { it.videoId == track.videoId }` which correctly removes the track from favorites (keeps items where predicate is FALSE).
- **No Compose compile issues** — All Compose APIs (Material3, foundation, runtime) are standard and compatible with AGP 8.7.3/Compose 1.6.x+.
- **Media3 1.5.1 APIs used** are stable: `ExoPlayer.Builder`, `MediaSession`, `MediaController`, `Player.Listener` all compile and run correctly.
- **Kotlin 2.0.21** syntax is compatible; no language migration issues found.

---
Total issues: 6 runtime crashes / critical concerns. No compileerrors.