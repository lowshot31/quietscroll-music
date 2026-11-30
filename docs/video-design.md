# QuietScroll video interface

The music interface is primarily the upstream Laya UI. QuietScroll adds the video entry point and integration; it does not claim authorship of that music design. See UPSTREAM.md and LICENSE for attribution.

The video controls are QuietScroll code, redesigned to share the music interface's rounded navigation, restrained surfaces and compact controls. YouTube and Instagram retain their content and social controls.

- Android and iOS: three services inside a capsule, separate music return button, inset playback dock with an always-centred auto-scroll control.
- Windows: service rail at wide sizes, capsule navigation at compact sizes, native video bounds following the actual content slot.
- Progress, elapsed time, total duration and playback state stay together. Selected services and enabled auto-scroll have a filled state.
- Themes retain high-contrast labels and system accessibility settings. Android uses static gradient surfaces; iOS uses native glass where supported. Windows uses static surface highlights, avoiding continuous blur work.
- Settings temporarily hide the Windows native video view and suspend automatic advancement so the HTML panel cannot render behind or click through to the video.

## Verification

Run node tools/smoke_video.cjs after packaging video/desktop. It launches an isolated, muted app, verifies native view sizing and centred auto-scroll at wide/850/430/360px, changes both themes, toggles repeat, tests service navigation and actual Shorts playback/end advancement. Live playback depends on YouTube availability.

Native Android/iOS changes require their respective app builds. Screenshots from the Windows parent HTML alone omit the native video; use a full window capture for design review.

The original source importer (tools/sync_video_sources.py) is a bootstrap tool. Re-running it replaces native video UI; do not use it for routine playback-resource updates.

## Actual captures

Android before:

![Previous Android controls](images/video/android-before.png)

Android after:

![Redesigned Android controls with auto-scroll active](images/video/android-after.png)

Windows:

![Redesigned Windows video window](images/video/windows-after.png)

![Windows playback settings](images/video/windows-settings.png)

## Development build checks

- Windows packaged helper: live YouTube playback, actual end-to-next advancement, native content-slot sizing, centred auto-scroll at wide/850/430/360px, service navigation, repeat, themes and settings dismissal passed.
- Windows complete native app: createDistributable passed. Optional local C++ components were not rebuilt because the compiler toolchain is absent.
- Android: assembleProdRelease passed, APK signed with the existing local personal key and installed over the previous build. Actual Shorts playback, centred auto-scroll, enabled/waiting state, playback sheet and dismissal passed on the emulator, with media volume zero.
- iOS: the same layout is in the SwiftUI source. Codemagic build 6b0d8a03ae3def2365e71e67 was queued from root commit 38794f9 and pins public runtime source 6bd9df399ddc3e7d7565f3c318412396ab1e699d. No iPhone runtime or screenshot pass is implied.

These are development changes. The published v1.0.0-rc.1 assets have not been replaced.
