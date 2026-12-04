# Browser account connection

The music client and video WebViews use website sessions. Official Google OAuth supports API account/playlist access but cannot sign those websites in. Voryve has no Google Cloud OAuth client. This connection uses the user's existing browser session with explicit confirmation and preserves the existing in-app account/profile confirmation.

## Platform decision

- iOS 18+: bundled Safari Web Extension. The default browser must be Safari for this flow. Enable Voryve 연결 once and permit the selected website.
- Android: Firefox Android extension; Chrome does not support this flow. The Firefox ZIP is an unsigned developer package and requires Mozilla signing before normal release installation.
- Keep in-app login as fallback. Opening a browser never means an account was connected.
- iOS 17 cannot export HttpOnly session cookies through this Safari API and must use in-app login.
- SideStore must keep the Safari extension and declared App Group when re-signing. Actual signed-device login remains unverified. No Apple/Google login is automated during QA.

## Receiver binding

An encrypted custom-scheme callback alone is insufficient. A malicious website can invent a pairing key; a malicious installed app can claim the callback scheme and decrypt that forged pairing. Rejected design: a shared custom-scheme cookie callback on both platforms.

Safari native messaging routes exclusively to the extension's containing native app. The host keeps its AES key in private Keychain storage and puts only state, service, expiry and SHA-256 key digest in the App Group. Before ANY cookie read, the popup asks its native extension to verify that request against the actual host request. The extension then delivers ciphertext into the same App Group under a cross-process file lock. The return link contains only state; a scheme hijacker gets no session data. The host also resumes import when activated manually. Cancel, replacement and delivery share the file lock.

Firefox Android returns an intent URI restricted to package com.personal.quietscroll. Mozilla's app-links implementation clears caller-supplied components but retains the package restriction. A different package claiming the scheme cannot receive this intent. No generic custom-scheme fallback. Android delivery still requires a device/extension integration test.

## Protocol and storage

1. Host creates a random 32-byte AES key and 24-byte state with five-minute expiry. One pending request per installation. Keychain on iOS; Android Keystore-backed encrypted preferences without plaintext fallback.
2. Host opens its exact static HTTPS connection page. Pair capability is in the URL fragment, never HTTP query parameters. No referrers, external scripts or network API on this page. The fragment is sensitive until the extension captures and clears it.
3. Extension only accepts that exact origin/path. No content script on Google, YouTube or Instagram login pages.
4. User logs in normally, opens the popup on the selected website and presses Connect. Cookie reads are permission-gated and scoped to a finite auth-cookie allowlist for YouTube OR Instagram. Never accounts.google.com.
5. AES-256-GCM: random 12-byte IV, AAD UTF-8 voryve-browser-login:1:<state>:<service>, base64url of IV + ciphertext + 16-byte tag. Safari ciphertext stays in the owned App Group; Android ciphertext goes to the package-bound intent.
6. Native validates size, expiry, state, authenticated service, cookie names/domains/path/value/expiry/duplicates before changing cookies. Invalid messages never install cookies. Consume valid requests before async writes.
7. Replace only selected-service auth cookies. Music uses existing live-page profile confirmation before adopting an account; video reloads the selected service. No raw session values, keys or callback payloads in logs.
8. No idle polling/network/background connection process. App-only proxy settings fail closed because they cannot cover the external browser.

The App Group contains a nonsecret pending request and sealed result only, with iOS complete file protection. No plaintext cookie files, clipboard export, developer account server or telemetry. The extension temporarily retains the pairing capability until completion/expiry; removes it after successful delivery.

## Alternatives

Registered OAuth suits a future API integration but does not solve website sessions. Copying arbitrary browser profiles would be intrusive and is not implemented. Safari native messaging plus a package-bound Android intent is selected over a falsely portable unbound callback. Missing browser capabilities fail closed.

## Evidence

- [Apple: Safari native messaging and App Groups](https://developer.apple.com/documentation/safariservices/messaging-between-the-app-and-javascript-in-a-safari-web-extension)
- [Mozilla compatibility: iOS HttpOnly cookie access from iOS 18](https://github.com/mdn/browser-compat-data/blob/main/webextensions/api/cookies.json)
- [Mozilla Android intent resolution](https://github.com/mozilla-firefox/firefox/blob/main/mobile/android/android-components/components/feature/app-links/src/main/java/mozilla/components/feature/app/links/AppLinksUseCases.kt)
- [Google native OAuth and redirect rules](https://developers.google.com/identity/protocols/oauth2/native-app)

## Repeatable verification

- node tools/test_browser_login.cjs: WebCrypto, scope/injection/expiry and malformed authenticated payload fixtures.
- node tools/test_browser_transport.cjs: forged Safari pair rejected before cookie reads, native-only delivery, Android package pin.
- gradle :shared:jvmTest --tests '*BrowserLoginEnvelopeTest': native decrypt and invalid/replayed delivery rejection.
- bash tools/test_browser_login_native.sh on macOS: Swift decrypts the same fixtures, converts cookies, exercises mailbox proof, cancellation, replacement, expiry and one-time consumption.
- python3 tools/build_browser_extension.py: reproducible Safari resources / Firefox developer package, no remote scripts.

Full APK/Windows/IPA builds and signed iPhone/Safari account confirmation are separate checks. Synthetic tests do not prove Google or Instagram accepted a transferred session; reauthentication may still be required.
