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
