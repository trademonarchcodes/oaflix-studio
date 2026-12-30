# Manifest Studio website and Android releases

## Website

The fresh static website lives in `website/` and is intentionally isolated from the Android project.

Deploy it with Cloudflare Pages after the final public domain is chosen:
- Framework preset: None
- Root directory: `website`
- Build command: leave empty
- Build output directory: `.`

Pages includes the landing page, separate Creator registration, registration success, and APK download page. Website sign-in is intentionally not offered; creators sign in only inside the Android app. The Android download button points to `/downloads/manifest-studio.apk`. A Cloudflare Pages Function at `website/functions/downloads/manifest-studio.apk.js` streams the latest official signed APK release through the Studio website, so visitors stay on `oaflixstudio.pages.dev` and do not get sent to GitHub.

After the final Pages URL exists, add that exact URL and its `/success.html` path to Supabase Authentication → URL Configuration → Redirect URLs. The registration page sends the email confirmation redirect to the deployed `/success.html` page.

The website uses only the Supabase publishable key. Never place a service-role key in this folder.

## Creator account flow

1. The applicant first submits a Creator application from MANIFEST Viewer.
2. A Super Admin reviews the portfolio and contacts the applicant.
3. After verification, the Admin sends the website's registration URL.
4. The applicant creates a new, separate Creator Auth account.
5. The success page displays the new Creator account UUID. The applicant shares this UUID with the MANIFEST team.
6. The Super Admin manually adds that UUID under Studio → Creators. Only then does the Creator account have Studio membership.
7. The Creator installs the APK and signs in with the new Creator account.

Application status changes do not create or activate memberships.

## Production Android release signing

The Studio app has its own signing identity. Do not reuse the MANIFEST Viewer keystore.

Create a permanent Android upload/release keystore on a secure computer and keep an offline backup. Never commit the keystore or passwords to GitHub. Add these repository Actions secrets in Settings → Secrets and variables → Actions:

- `STUDIO_ANDROID_KEYSTORE_BASE64`: base64-encoded contents of the Studio .jks file
- `STUDIO_ANDROID_KEYSTORE_PASSWORD`
- `STUDIO_ANDROID_KEY_ALIAS`
- `STUDIO_ANDROID_KEY_PASSWORD`

The workflow refuses to publish if any secret is missing. It builds a production APK with application ID `com.devlyon.oaflixstudio`, verifies the APK signature and package ID, then publishes an official release. The native app checks only non-prerelease releases and offers the APK through Android's installer.

Important: a debug APK previously installed with the `.debug` application ID cannot be upgraded in place to the production package. Install the first production-signed APK once; subsequent releases can update over it as long as the Studio keystore is preserved.

## Versioning

Increase the Android version code for every release. Use the workflow's manual dispatch inputs for controlled releases. Do not rotate or replace the Studio signing key after production distribution.

### Generate the dedicated Studio keystore

Run this on a secure computer with JDK 17 or newer. Keep the keystore and passwords in a secure offline backup; never commit them.

```bash
keytool -genkeypair -v -keystore oaflix-studio-release.jks -alias oaflix-studio -keyalg RSA -keysize 4096 -validity 10000
base64 -w 0 oaflix-studio-release.jks
```

Copy the single-line Base64 output into the `STUDIO_ANDROID_KEYSTORE_BASE64` Actions secret. Add the exact store password, alias (`oaflix-studio` if you used the command above), and key password as the other three secrets. On Windows PowerShell, generate Base64 with:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("oaflix-studio-release.jks"))
```

The release workflow uses the GitHub Actions run number as the Android version code so each published build has a higher version than the previous build.


Cloudflare Pages deployment is configured to publish repository updates to this website project; the latest APK is served by the Pages Function route without exposing a GitHub redirect.


The public Studio website has three primary destinations: `/` (home), `/register.html` (Creator sign-up), and `/login.html` (download the app and sign in inside the app). The APK download button uses `/downloads/manifest-studio.apk` on this website.
