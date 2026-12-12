# Third-party notices

This app bundles or links against the following third-party components.

## FFmpegKit for Android (maintained fork)

- Artifact: `dev.ffmpegkit-maintained:ffmpeg-kit-audio:8.1.7`
- Project: https://github.com/ffmpegkit-maintained/ffmpeg
- License: GNU Lesser General Public License v3.0 (LGPL-3.0)
- Notes: FFmpegKit was originally created by Taner Sener / Arthenica. This project uses the
  community-maintained continuation. The AAR contains its own `THIRD-PARTY-NOTICES.txt`.

## FFmpeg and libmp3lame

- Project: https://ffmpeg.org/
- LAME: https://lame.sourceforge.io/
- License: LGPL (FFmpeg build configured as LGPL; LAME is LGPL)
- Notes: The audio variant includes the `libmp3lame` encoder used for MP3 output.

## SmartException

- Artifact: `com.arthenica:smart-exception-java:0.2.1`
- License: BSD 3-Clause
- Notes: Runtime dependency of FFmpegKit's Java API.

## AndroidX / Material Components

- AndroidX libraries: Apache License 2.0
- Material Components for Android: Apache License 2.0

## Compliance note

The app dynamically links FFmpegKit/LGPL native libraries. If you distribute a built APK, keep
the license notices shipped inside the AAR, provide the corresponding source (or a written offer
where permitted), and allow users to replace the LGPL library as required by LGPL. This document
is not legal advice.
