# Changelog

All notable changes to this project are documented in this file.

## [1.2.0] - 2026-12-12

### Added

- In-app audio player with play/pause, seek bar, ±10 second skip and sharing.
- Dedicated file manager screen for all converted files.
- File manager and history actions for rename, share and delete.
- Audio focus handling and automatic pause when playback leaves the foreground.

### Changed

- The home screen now previews the four most recent files; the file manager shows the full list.
- History retention increased from 30 to 100 records.

## [1.1.0] - 2026-11-17

### Added

- Rename converted MP3 files from the history list.
- Validation for empty names, invalid characters and duplicate names.
- Rename support for both MediaStore files (Android 10+) and app-scoped files (Android 8/9).

## [1.0.0] - 2026-11-16

### Added

- Select a video through the Storage Access Framework.
- Extract the audio track and encode it to MP3 with FFmpegKit + LAME.
- Bitrate options: 128, 192 and 320 kbps at 44.1 kHz.
- Foreground-service conversion with notification progress and cancellation.
- Save output to `Music/SwitchMp3` through MediaStore.
- Local conversion history with sharing and deletion.
- No-audio detection and storage-space checks.
