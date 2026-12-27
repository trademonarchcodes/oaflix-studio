# Manifest Studio — Android App

<p align="center"><img src="https://raw.githubusercontent.com/trademonarchcodes/oaflix-studio/main/website/assets/manifest-wordmark.svg" alt="MANIFEST" width="420"></p>

This repository contains the native **Manifest Studio Android application**, the creator and administration companion for Manifest Cinema.

## Project structure

- `android/` — native Android application source (Kotlin).
- `.github/workflows/` — Android build and release workflows.
- `supabase/migrations/` — database schema and secure management operations.
- `workers/` — backend Worker components where applicable.

## Infrastructure compatibility

The existing Android application ID, Firebase configuration, Supabase project, authentication, storage bucket and signing identity are intentionally preserved so existing installations and creator accounts continue to work.

The shared storage bucket name `oaflix-media` is an internal backend identifier and remains unchanged during the visible rebrand.

## App branding
- App name: **Manifest Studio**.
- Launcher icon: official red Manifest M.
- In-app brand mark: Manifest M with MANIFEST wordmark.
