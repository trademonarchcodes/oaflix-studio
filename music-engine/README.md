# OAFLIX Adaptive Cinematic Soundtrack Engine

A self-hosted orchestration service for the free/open-weight ACE-Step 1.5 music model. It turns scene descriptions produced by OAFLIX's video analysis into **one continuous soundtrack**.

## What it does

1. Receives an ordered scene list from Trailer AI or Shorts AI.
2. Generates one instrumental music passage per scene using the same overall musical identity.
3. Crossfades the passages and renders one WAV soundtrack whose duration matches the video.
4. Returns one audio file to Studio for preview and final video mixing.

The soundtrack is not a playlist: the intermediate passages are composed into one continuous audio file.

## No paid music API

ACE-Step runs on hardware you control. There is no per-generation music API fee. The model and this orchestration layer are open-source, but the computer/GPU, electricity, internet connection and storage used to host it are not magically free. This repository does not provision paid cloud compute.

## Run it

Install and start ACE-Step 1.5 using its official instructions:
https://github.com/ACE-Music/ACE-Step-1.5

Start its API server on a private machine/network (default port 8001). Then:

```bash
cd music-engine
python -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
export ACE_STEP_API_BASE_URL=http://127.0.0.1:8001
export OAFLIX_MUSIC_API_KEY='choose-a-long-random-secret'
uvicorn app:app --host 0.0.0.0 --port 8090
```

Install FFmpeg on the same machine and ensure `ffmpeg` is on PATH. Keep this service behind HTTPS or a private network. Never commit the access token or expose an unauthenticated public endpoint.

## Request contract

`POST /v1/adaptive-soundtrack` with `Authorization: Bearer <OAFLIX_MUSIC_API_KEY>`:

```json
{
  "video_duration_sec": 42,
  "style": "cinematic orchestral score, restrained low strings and evolving brass",
  "bpm": 96,
  "key_scale": "D Minor",
  "scenes": [
    {"start_sec": 0, "end_sec": 12, "visual_summary": "A lone character walks through a rain-soaked city", "mood": "mysterious and uneasy", "intensity": 2},
    {"start_sec": 12, "end_sec": 27, "visual_summary": "Two characters reunite in a crowded station", "mood": "emotional and hopeful", "intensity": 5},
    {"start_sec": 27, "end_sec": 42, "visual_summary": "A fast chase through a collapsing building", "mood": "urgent, dangerous, explosive", "intensity": 9}
  ]
}
```

Returns one `audio/wav` file. Scene descriptions must be supplied by OAFLIX's video-scene analysis; this service does not pretend that music generation itself understands the video.

## Integration status

This is the shared music-generation/arrangement backend contract for Trailer AI and Shorts AI. Android-side scene extraction, the secure endpoint configuration, preview/replace controls, and Media3 audio mixing are separate integration steps and must be compiled and tested before this is described as a shipped feature.

## Operational notes

- ACE-Step generation is asynchronous; this service polls its documented task API.
- Each scene is generated with a consistent style prompt and crossfaded into one WAV.
- Very short scenes are generated at ACE-Step's minimum supported duration and trimmed during arrangement.
- Generation can take time and needs capable hardware. The Android app must show progress and allow video export without music if the engine is unavailable.
