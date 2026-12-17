import asyncio
import json
import os
import shutil
import subprocess
import tempfile
import time
from pathlib import Path
from typing import List
from urllib.parse import urlparse

import httpx
from fastapi import FastAPI, Header, HTTPException
from starlette.background import BackgroundTask
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

ACE_BASE = os.getenv("ACE_STEP_API_BASE_URL", "http://127.0.0.1:8001").rstrip("/")
ACE_KEY = os.getenv("ACE_STEP_API_KEY", "")
OAFLIX_KEY = os.getenv("OAFLIX_MUSIC_API_KEY", "")
POLL_SECONDS = float(os.getenv("ACE_STEP_POLL_SECONDS", "2"))
TASK_TIMEOUT = int(os.getenv("ACE_STEP_TASK_TIMEOUT_SECONDS", "900"))
CROSSFADE_SECONDS = max(0.25, min(4.0, float(os.getenv("OAFLIX_MUSIC_CROSSFADE_SECONDS", "1.5"))))

app = FastAPI(title="OAFLIX Adaptive Soundtrack Engine", version="0.1.0")


class Scene(BaseModel):
    start_sec: float = Field(ge=0)
    end_sec: float = Field(gt=0)
    visual_summary: str = Field(min_length=3, max_length=500)
    mood: str = Field(default="cinematic", max_length=100)
    intensity: int = Field(default=5, ge=1, le=10)


class ComposeRequest(BaseModel):
    video_duration_sec: float = Field(gt=0, le=600)
    scenes: List[Scene] = Field(min_length=1, max_length=24)
    style: str = Field(default="cinematic orchestral score", max_length=180)
    bpm: int = Field(default=96, ge=30, le=300)
    key_scale: str = Field(default="D Minor", max_length=40)


def _auth(authorization: str | None) -> None:
    if not OAFLIX_KEY:
        raise HTTPException(503, "OAFLIX_MUSIC_API_KEY is not configured on the engine.")
    if authorization != f"Bearer {OAFLIX_KEY}":
        raise HTTPException(401, "Invalid OAFLIX music-engine token.")


def _scene_prompt(scene: Scene, style: str, index: int, count: int) -> str:
    position = "opening" if index == 0 else ("finale" if index == count - 1 else "middle passage")
    return (
        f"Instrumental section of ONE continuous cinematic film score, {position}. "
        f"Keep the same musical identity throughout: {style}. "
        f"Visual scene: {scene.visual_summary}. Emotional character: {scene.mood}. "
        f"Intensity {scene.intensity} out of 10. No vocals or lyrics. "
        "Create a flowing passage with a natural lead-in and unresolved musical tail "
        "that can blend into the next passage. Maintain compatible harmony, timbre "
        "and orchestration with the other sections; do not sound like a separate song."
    )


async def _ace_generate(client: httpx.AsyncClient, prompt: str, duration: float, folder: Path, index: int, bpm: int, key_scale: str) -> Path:
    payload = {
        "prompt": prompt,
        "task_type": "text2music",
        "audio_duration": max(10.0, min(600.0, duration)),
        "bpm": bpm,
        "key_scale": key_scale,
        "time_signature": "4",
        "audio_format": "wav",
        "thinking": False,
        "inference_steps": 8,
        "batch_size": 1,
    }
    headers = {"Content-Type": "application/json"}
    if ACE_KEY:
        headers["Authorization"] = f"Bearer {ACE_KEY}"
    response = await client.post(f"{ACE_BASE}/release_task", json=payload, headers=headers)
    response.raise_for_status()
    task_id = response.json().get("data", {}).get("task_id")
    if not task_id:
        raise RuntimeError("ACE-Step did not return a task_id.")

    deadline = time.monotonic() + TASK_TIMEOUT
    result_rows = None
    while time.monotonic() < deadline:
        query = await client.post(
            f"{ACE_BASE}/query_result",
            json={"task_id_list": [task_id]},
            headers=headers,
        )
        query.raise_for_status()
        rows = query.json().get("data") or []
        if rows:
            row = rows[0]
            status = int(row.get("status", 0))
            if status == 2:
                raise RuntimeError(f"ACE-Step generation failed for scene {index + 1}.")
            if status == 1:
                raw = row.get("result", "[]")
                result_rows = json.loads(raw) if isinstance(raw, str) else raw
                break
        await asyncio.sleep(POLL_SECONDS)
    if not result_rows:
        raise TimeoutError(f"ACE-Step timed out generating scene {index + 1}.")
    audio_path = next((item.get("file") for item in result_rows if item.get("file")), None)
    if not audio_path:
        raise RuntimeError("ACE-Step completed without an audio file.")

    parsed = urlparse(audio_path)
    if parsed.scheme or parsed.netloc:
        if parsed.netloc != urlparse(ACE_BASE).netloc:
            raise RuntimeError("ACE-Step returned an audio URL outside its configured service.")
        audio_url = audio_path
    else:
        audio_url = f"{ACE_BASE}/{audio_path.lstrip('/')}"
    audio = await client.get(audio_url, headers=headers)
    audio.raise_for_status()
    target = folder / f"scene_{index:02d}.wav"
    target.write_bytes(audio.content)
    return target


def _render_single_track(files: List[Path], durations: List[float], output: Path) -> None:
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        raise RuntimeError("FFmpeg is required by the OAFLIX soundtrack engine.")
    if len(files) == 1:
        subprocess.run(
            [ffmpeg, "-y", "-i", str(files[0]), "-t", f"{durations[0]:.3f}",
             "-af", f"afade=t=in:st=0:d=0.8,afade=t=out:st={max(0.0, durations[0] - 1.2):.3f}:d=1.2",
             "-ac", "2", "-ar", "44100", str(output)],
            check=True, capture_output=True, text=True,
        )
        return

    args = [ffmpeg, "-y"]
    for path in files:
        args += ["-i", str(path)]
    filters = []
    first_duration = durations[0]
    filters.append(f"[0:a]atrim=0:{first_duration:.3f},asetpts=PTS-STARTPTS[s0]")
    previous = "[s0]"
    for index in range(1, len(files)):
        fade = min(CROSSFADE_SECONDS, max(0.25, durations[index] / 3.0))
        segment_duration = durations[index] + fade
        segment_label = f"seg{index}"
        mix_label = f"mix{index}"
        filters.append(
            f"[{index}:a]atrim=0:{segment_duration:.3f},"
            f"asetpts=PTS-STARTPTS[{segment_label}]"
        )
        filters.append(
            f"{previous}[{segment_label}]acrossfade=d={fade:.3f}:c1=tri:c2=tri[{mix_label}]"
        )
        previous = f"[{mix_label}]"
    total_duration = sum(durations)
    filters.append(
        f"{previous}afade=t=in:st=0:d=0.8,afade=t=out:st={max(0.0, total_duration - 1.2):.3f}:d=1.2,"
        f"atrim=0:{total_duration:.3f},asetpts=PTS-STARTPTS[out]"
    )
    args += [
        "-filter_complex", ";".join(filters), "-map", "[out]",
        "-ac", "2", "-ar", "44100", str(output),
    ]
    subprocess.run(args, check=True, capture_output=True, text=True)


def _continuous_scene_durations(scenes: List[Scene], video_duration: float) -> List[float]:
    ordered = sorted(scenes, key=lambda scene: scene.start_sec)
    if ordered[0].start_sec > 0.25:
        raise HTTPException(422, "Scene analysis must start at the beginning of the video.")
    if abs(ordered[-1].end_sec - video_duration) > 0.75:
        raise HTTPException(422, "Scene analysis must cover the end of the video.")
    durations = []
    previous_end = 0.0
    for scene in ordered:
        if scene.end_sec <= scene.start_sec or scene.start_sec < previous_end - 0.25:
            raise HTTPException(422, "Scene intervals must be ordered and non-overlapping.")
        if scene.start_sec - previous_end > 0.75:
            raise HTTPException(422, "Scene analysis contains a gap larger than 0.75 seconds.")
        if scene.end_sec > video_duration + 0.25:
            raise HTTPException(422, "A scene extends beyond the video duration.")
        # Small detection gaps are absorbed into the preceding cue; the final
        # durations always form one contiguous timeline matching the video.
        durations.append(scene.end_sec - previous_end)
        previous_end = scene.end_sec
    durations[-1] += video_duration - previous_end
    if any(duration <= 0 for duration in durations):
        raise HTTPException(422, "Every scene must have a positive duration.")
    return durations


@app.get("/health")
async def health():
    return {"status": "ok", "engine": "ACE-Step 1.5", "mode": "self-hosted"}


@app.post("/v1/adaptive-soundtrack")
async def adaptive_soundtrack(body: ComposeRequest, authorization: str | None = Header(default=None)):
    _auth(authorization)
    scenes = sorted(body.scenes, key=lambda scene: scene.start_sec)
    durations = _continuous_scene_durations(scenes, body.video_duration_sec)
    folder = Path(tempfile.mkdtemp(prefix="oaflix-music-"))
    try:
        generated = []
        async with httpx.AsyncClient(timeout=httpx.Timeout(float(TASK_TIMEOUT), connect=20.0)) as client:
            for index, scene in enumerate(scenes):
                requested = durations[index] + (CROSSFADE_SECONDS if index > 0 else 0.0)
                generated.append(await _ace_generate(
                    client, _scene_prompt(scene, body.style, index, len(scenes)),
                    requested, folder, index, body.bpm, body.key_scale,
                ))
        output = folder / "oaflix-adaptive-soundtrack.wav"
        try:
            _render_single_track(generated, durations, output)
        except subprocess.CalledProcessError as exc:
            detail = exc.stderr[-1200:] if exc.stderr else "FFmpeg error"
            raise HTTPException(502, f"Audio arrangement failed: {detail}")
        except RuntimeError as exc:
            raise HTTPException(503, str(exc))
        return FileResponse(
            str(output),
            media_type="audio/wav",
            filename="OAFLIX-Adaptive-Soundtrack.wav",
            background=BackgroundTask(shutil.rmtree, folder, ignore_errors=True),
        )
    except HTTPException:
        shutil.rmtree(folder, ignore_errors=True)
        raise
    except (httpx.HTTPError, RuntimeError, TimeoutError, ValueError) as exc:
        shutil.rmtree(folder, ignore_errors=True)
        raise HTTPException(502, f"Music generation failed: {str(exc)[:500]}")
