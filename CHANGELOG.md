# Changelog

## 1.9.0
- Added binary-signature detection for ZIP-based `.xcl` packages.
- Preserved `.xcl` extension for ZIP64 repacking of ZIP-compatible XCL inputs.
- Preserved archive entry paths and contents during repacking.
- Added unit tests for ZIP signature detection.
- Updated app branding, CI artifact name, and documentation.
- Non-ZIP XCL remains an opaque file; no unsupported native format is assumed.

## 1.1.0 baseline
- Original Kotlin/Jetpack Compose app with ZIP64 and 7z output.

## 2.0.0
- Added ZIP/ZIP64, ZIP-based XCL, 7z, TAR and compressed TAR/single-stream extraction.
- Added pause/resume/cancel controls, persisted queue restoration, extraction throughput and ETA.
- Added conservative metadata-only JPEG, PNG, MP3 and WAV optimizers for individually selected files.
- Added extraction path/collision/link protections and 7z temporary-storage preflight.

## 2.0.1
- Fixed JPEG metadata cleanup so EXIF/XMP APP1, IPTC APP13, and COM segments are removed as expected.
- Preserved APP2 ICC profiles and APP14 Adobe color-transform segments to avoid changing color interpretation.
- Added a regression test proving APP1 removal, APP2 preservation, and unchanged JPEG scan bytes.
- Updated CI artifact name and app version to 2.0.1.


## 2.1.0
- Redesigned the app into a combined photo-compressor and archive-tools experience.
- Added multi-photo selection and JPEG quality-based compression to a selected output folder.
- Preserved the existing archive and file-processing workspace as a separate navigation destination.
- Added settings overview and refreshed blue/white Material 3 styling.

## 2.2.0
- Added JPEG, PNG and WebP photo output choices.
- Added centered square crop and maximum output dimensions.
- Added EXIF orientation correction before image export.
- Kept original photos unchanged.


## 2.3.0
- Added downsampled before/after image preview for the first selected photo.
- Added centered crop presets for Original, 1:1, 4:3, 16:9, 3:2 and 9:16.
- Streamed image metadata/bounds/decode operations instead of reading the complete compressed source into a byte array. Maximum-dimension mode uses sampled decoding to reduce memory use.
- Fixed duplicate output filename extension handling.
- Android build and device validation remain pending.


## 2.4.0 — adjustable freeform crop

- Added independent left, top, right and bottom crop-boundary controls (percentage sliders).
- Crop boundaries are applied after EXIF orientation correction and the selected centered aspect-ratio preset.
- Added a one-tap reset for the crop boundaries.
- Existing before/after preview, aspect-ratio presets, sampled decoding, archive tools and settings are retained.
- The crop editor uses sliders; direct finger-drag handles over the preview are not included in this release.
- No Android Gradle build, lint, emulator or physical-device test was performed in this environment.
