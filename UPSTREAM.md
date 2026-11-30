# Source and changes

QuietScroll is based on 04pril/Laya at commit 430f9d8eaba451588c4f9247eb0107929959b4a5, itself derived from impin2rex/Laya and BitChord. The original authors, GPLv3 license, dependency notices and source history are retained.

This fork combines Laya's native music engine and source/download system with the original QuietScroll video engine by lowshot31 and contributors. The application ID remains com.personal.quietscroll. It is one app with music and video modes, rather than a separate installed music application.

Our changes:

- Open YouTube, Shorts and Reels on demand from the music home screen. Android/iOS use the original native QuietScroll video surface. Windows bundles a video-only component which runs only while that mode is open.
- Pause the previous audio owner when entering the other mode. Destroy/clear the video surface when returning to music.
- Validate audio headers and declared byte counts before publishing a downloaded file. Reject HTML/JSON/playlist errors disguised as audio.
- Default to still album artwork and direct guest startup; animated Canvas and account setup remain opt-in.
- Keep Wi-Fi playback and explicit downloads lossless where the configured source supplies it. Mobile streaming defaults to the High tier; users can change it.
- Remove automatic installation-presence pings and automatic renewal from external browser cookie databases. Explicit login/import UI remains a user action.
- Use this repository for updates, keep signing keys out of source and build personal-signing iOS packages without an Apple account.

Source modules and credit:

- Music, source matching, provider verification and native audio: Laya/BitChord contributors, GPLv3.
- Built-in provider protocol includes code ported by Laya from Mornye and SpotiFLAC-Extension, LGPL-3.0; see their source comments and notices.
- Video integration and validation additions: QuietScroll contributors, distributed under this project's GPLv3 license.

The third-party lossless broker requires the listener's browser verification. A FLAC container is not evidence that an upstream recording was mastered losslessly. We do not re-encode YouTube's lossy audio and label it restored lossless audio.
