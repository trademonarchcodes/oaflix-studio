# OAFLIX Studio — Android APK

This repository is the native **OAFLIX Studio Android application**. It is not a web-site repository.

## Project structure

- `android/` — native Android application source (Kotlin).
- `.github/workflows/android-apk.yml` — builds the installable OAFLIX Studio APK.
- `supabase/migrations/` — database schema, role permissions, content publishing, genres, and secure management operations used by the APK.
- `workers/` — backend Worker components used by OAFLIX where applicable.

## Build the APK

The GitHub Actions workflow **Build OAFLIX Studio Android APK** runs for Android source changes and can also be started manually from the Actions tab.

It builds the Android project with JDK 17 and Android SDK 35, then publishes an installable debug APK artifact and prerelease.

## Content publishing

OAFLIX Studio is the publisher/admin companion app for the OAFLIX catalogue. Its native Android screens are the source of truth for Studio UI. Keep publisher/admin workflows in `android/app/src/main/java/com/devlyon/oaflixstudio/MainActivity.kt`; do not add a separate Studio website.

The app uses the existing OAFLIX Supabase project and the shared private `oaflix-media` storage bucket. Never ship service-role credentials in the APK.

## Database

Migrations in `supabase/migrations/` define the Studio roles, review permissions, media access, content types, genre catalogue, and ownership-protected edit/delete operations. Apply migrations to the linked Supabase project before relying on new database features.

## No separate Studio website

The standalone HTML/CSS/JavaScript Studio website has been removed from this repository. This project is maintained as the Android APK only.
