# Bulk Compressor Ultimate — Android source project

**Version:** 2.0.1 (development release; not yet production-validated)

Bulk Compressor is an Android app for packaging selected files, folders and ZIP archives into ZIP64 or 7z archives. It uses Android's Storage Access Framework so users choose their own input and output locations.

## Current implemented capabilities

- Select multiple files and folders.
- Persist Storage Access Framework permissions when the provider supports it.
- Create ZIP64 archives using Apache Commons Compress. ZIP64 mode is forced so streamed entries with unknown sizes can exceed classic ZIP limits.
- Create 7z archives using LZMA2.
- Repack standard ZIP inputs by reading their entries; preserve each entry's relative path.
- Detect ZIP-based `.xcl` packages by their binary ZIP signature (not by filename alone).
- Preserve the `.xcl` extension when a ZIP-based XCL package is repacked as ZIP64.
- Preserve internal paths and files such as `.twee`, `.meta`, and image assets. The supplied `CompatibilityPatch.xcl` sample was inspected: it is a ZIP container containing a Twee script, YAML-like `.meta` manifest and JPG assets.
- Treat non-ZIP `.xcl` files as opaque files; the sample does not prove that every product using `.xcl` has the same format.
- Choosing 7z converts an archive input to a `.7z` container; it does not pretend the resulting file is still XCL.
- Stream file contents with a fixed-size buffer rather than loading whole media files into memory.
- Reject unsafe archive entry paths and duplicate output entry names.
- Avoid including the newly-created output file when compressing a folder into that same folder.
- Keep source files unchanged. Output files use a new `_packed` name.
- JPEG metadata cleanup removes EXIF/XMP (APP1), IPTC (APP13), and comment segments while preserving ICC profile (APP2), Adobe color transform (APP14), and image scan bytes. This is metadata removal, not byte-for-byte preservation of the original file.\n- Optional JavaScript cleanup is available, but it modifies source contents and is therefore **not lossless**. Leave it off when exact byte preservation is required.
- GitHub Actions workflow runs unit tests, Android lint, and debug/release APK builds.

## Important: lossless compression vs media optimization

This release performs **archive compression**, not codec-level media optimization. ZIP/7z can losslessly wrap JPG, PNG, MP4, MKV, MP3, APK, PDF and other files, but already-compressed formats often become slightly larger because of archive overhead.

JPEG metadata stripping is implemented as an opt-in metadata operation; no image/video/audio transcoding is performed. Such operations must be separate, explicitly opt-in tools. Re-encoding media cannot generally guarantee identical encoded data, and metadata removal changes the original file bytes even when visible/audio quality is unchanged.

## Large files and storage

- ZIP output is configured for ZIP64. Actual support still depends on the Android document provider, destination filesystem, available storage, and the ZIP readers used afterward.
- The 7z writer currently creates a temporary `.7z` file in the app cache and then copies it to the selected destination. This requires temporary free space approximately equal to the finished 7z archive and is a known limitation for very large jobs.
- There is no verified 4 GB / 10 GB / 50 GB device test result included with this source. Do not treat the project as certified for those sizes until the release test matrix has been run on real Android devices and storage providers.
- ZIP64's use of ZIP64 structures can reduce compatibility with very old ZIP utilities. Use a modern archive manager.

## XCL compatibility details

The app reads the first four bytes of a selected `.xcl` file. If they match a supported ZIP signature, the item is handled as a ZIP-based XCL package. When ZIP64 is selected, the output keeps the `.xcl` extension and repacks the entries while retaining their relative paths and bytes. The app does not rewrite `.meta` content, resolve mod dependencies, validate game-specific schema rules, or optimize JPG assets. Those operations are intentionally not implied by container compatibility.

The supplied sample `CompatibilityPatch.xcl` was confirmed as ZIP-compatible and contains `CompatibilityPatch.twee`, `CompatibilityPatch.meta`, and `img/places/bar/drinks/*.jpg`. Other XCL variants must be identified from additional samples before being supported.

## Build with GitHub Actions (Android / browser)

1. Create an empty GitHub repository.
2. Upload the contents of this project while preserving folder structure, including `.github/workflows/build.yml`.
3. Open **Actions** and enable workflows if GitHub asks.
4. Run **Android CI** using **Run workflow**, or push a commit.
5. Wait for tests, lint and both APK build tasks to finish.
6. Download the `BulkCompressor-2.0.1-APKs` artifact from the successful workflow run.

The release APK produced by this workflow is unsigned. It is suitable for local testing, not Play Store publishing. Configure a protected signing key and a signing workflow before distributing a production release.

## Local build requirements

- JDK 17
- Android SDK / Android Gradle Plugin 8.5.2
- Gradle 8.7
- Android SDK Platform 34

Run:

```bash
gradle testDebugUnitTest lintDebug assembleDebug assembleRelease --no-daemon
```

## Release checklist still required

- [ ] Successful GitHub Actions run for tests, lint, debug and release builds.
- [ ] Install and smoke-test on Android 8 through current supported Android versions.
- [ ] Test SAF providers (local storage, SD card and supported cloud/document providers).
- [ ] Test ZIP64 archives with individual entries and total output above 4 GiB.
- [ ] Test 7z output above 4 GiB and verify available temporary storage handling.
- [ ] Verify produced archives with at least two independent archive readers.
- [ ] Test cancellation, low-storage failure, app process death and provider permission revocation.
- [ ] Add real-time byte progress, speed/ETA, persistent job recovery and robust resume semantics before claiming a polished production UX.
- [ ] Add separately tested lossless media optimization only if codec-specific libraries and fidelity checks are included.
- [ ] Test ZIP-based XCL repacking against the supplied sample and a game mod loader; verify the loader accepts the resulting `.xcl`.
- [ ] Obtain samples/specifications for non-ZIP XCL variants before adding native format adapters.
- [ ] Configure signing, privacy policy, license notices and release metadata before public distribution.

Until these checks pass, describe this project as a **release candidate**, not a production-certified app.


## Version 2.0.0 implementation update

- Added streaming extraction for ZIP/ZIP64, ZIP-based XCL, 7z, TAR, TAR.GZ/TGZ, TAR.BZ2/TBZ2, TAR.XZ/TXZ, GZIP, BZIP2 and XZ. 7z extraction stages the archive in app cache because the 7z reader needs random access; a free-space preflight is performed.
- Added traversal, duplicate/case-collision, existing-output and TAR link protections during extraction.
- Added pause/resume/cancel controls at safe processing checkpoints.
- Added persisted queue records so pending items can be restored after process death when Android URI permissions remain valid. Restored jobs are shown as ready to retry; they are not silently auto-executed.
- Added live extracted-byte count, throughput and approximate ETA. A reliable percentage is shown only when a total is known; stream-only extraction remains indeterminate.
- Added metadata-only optimizers for JPEG, PNG, MP3 and WAV when compressing an individual selected media file. They do not re-encode media; original bytes are retained if the candidate is not smaller or parsing fails. JPEG EXIF orientation and PNG eXIf are retained to avoid changing appearance.

### Important limitations

- Media optimization is currently applied to individually selected files, not recursively to media entries inside folders or archives.
- TIFF, AVIF, HEIC, AAC, OGG, MKV, MOV and AVI remain pass-through; no unsafe transcoding is performed. GIF and FLAC optimizers are not included in this source version.
- ZIP and XCL extraction are streaming. 7z requires temporary cache storage. Cloud providers may not support every operation; device/SAF tests are still required.
- Queue state is persisted, but in-flight extraction is not byte-offset resumable. A terminated item must be restarted from its beginning. Pause/resume works while the process is alive.
- No full Android Gradle build, emulator/device run, 4 GB+ stress test or production signing was performed in this environment.
