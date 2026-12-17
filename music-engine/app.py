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
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

ACE_BASE = os.getenv("ACE_STEP_API_BASE_URL", "http://127.0.0.1:8001").rstrip("/")
ACE_KEY = os.getenv("ACE_STEP_API_KEY", "")
OAFLIX_KEY = os.getenv("OAFLIX_MUSIC_API_KEY", "")
POLL_SECONDS = float(os.getenv("ACE_STEP_POLL_SECONDS", "2"))
TASK_TIMEOUT = int(os.getenv("ACE_STEP_TASK_TIMEOUT_SECONDS", "900"))
CROSSFADE_SECONDS = float(os.getenv("OAFLIX_MUSIC_CROSSFADE_SECONDS", "1.5"))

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
    instrumental: bool = True


def _auth(authorization: str | None) -> None:
    if not OAFLIX_KEY:
        raise HTTPException(503, "OAFLIX_MUSIC_API_KEY is not configured on the engine.")
    if authorization != f"Bearer {OAFLIX_KEY}":
        raise HTTPException(401, "Invalid OAFLIX music-engine token.")


def _scene_prompt(scene: Scene, style: str, index: int, count: int) -> str:
    position = "opening" if index == 0 else ("finale" if index == count - 1 else "middle passage")
    return (
        f"One section of a single continuous cinematic film score, {position}. "
        f"Overall musical identity: {style}. "
        f"Visual scene: {scene.visual_summary}. Emotional character: {scene.mood}. "
        f"Intensity {scene.intensity} out of 10. Instrumental score only, no vocals, "
        "no lyrics, no abrupt ending, no silence, preserve a coherent harmonic and "
        "orchestral identity so this section can crossfade seamlessly with adjacent "
        "sections of the same soundtrack. Develop the music naturally rather than "
        "sounding like a separate unrelated song."
    )


async def _ace_generate(client: httpx.AsyncClient, prompt: str, duration: float, folder: Path, index: int) -> Path:
    payload = {
        "prompt": prompt,
        "task_type": "text2music",
        "audio_duration": max(10.0, min(600.0, duration)),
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
        await __import__("asyncio").sleep(POLL_SECONDS)
    if not result_rows:
        raise TimeoutError(f"ACE-Step timed out generating scene {index + 1}.")
    audio_path = next((item.get("file") for item in result_rows if item.get("file")), None)
    if not audio_path:
        raise RuntimeError("ACE-Step completed without an audio file.")
    parsed = urlparse(audio_path)
    # Only accept a path on the configured ACE-Step service; never fetch arbitrary result URLs.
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
             "-af", "afade=t=in:st=0:d=0.8,afade=t=out:st=0:d=1.2",
             "-ac", "2", "-ar", "44100", str(output)],
            check=True, capture_output=True, text=True,
        )
        return

    # The first section occupies its scene duration. Each later section includes
    # the overlap needed to crossfade into it, so the final track equals video duration.
    args = [ffmpeg, "-y"]
    for path in files:
        args += ["-i", str(path)]
    filters = []
    first = f"[0:a]atrim=0:{durations[0]:.3f},asetpts=PTS-STARTPTS[a0]"
    filters.append(first)
    previous = "[a0]"
    for index in range(1, len(files)):
        label = f"a{index}"
        fade = min(CROSSFADE_SECONDS, max(0.25, durations[index] / 3.0))
        filters.append(
            f"{previous}[{index}:a]atrim=0:{durations[index] + fade:.3f},"
            f"asetpts=PTS-STARTPTS,acrossfade=d={fade:.3f}:c1=tri:c2=tri[{label}]"
        )
        previous = f"[{label}]"
    filters.append(f"{previous}afade=t=in:st=0:d=0.8,afade=t=out:st=0:d=1.2,atrim=0:{sum(durations):.3f},asetpts=PTS-STARTPTS[out]")
    args += ["-filter_complex", ";".join(filters), "-map", "[out]", "-ac", "2", "-ar", "44100", str(output)]
    subprocess.run(args, check=True, capture_output=True, text=True)


@app.get("/health")
async def health():
    return {"status": "ok", "engine": "ACE-Step 1.5", "mode": "self-hosted"}


@app.post("/v1/adaptive-soundtrack")
async def adaptive_soundtrack(body: ComposeRequest, authorization: str | None = Header(default=None)):
    _auth(authorization)
    scenes = sorted(body.scenes, key=lambda scene: scene.start_sec)
    if scenes[0].start_sec > 1.0 or scenes[-1].end_sec < body.video_duration_sec - 1.0:
        raise HTTPException(422, "Scene analysis must cover the beginning and end of the video.")
    previous_end = 0.0
    for scene in scenes:
        if scene.end_sec <= scene.start_sec or scene.start_sec < previous_end - 0.25:
            raise HTTPException(422, "Scene intervals must be ordered and non-overlapping.")
        if scene.end_sec > body.video_duration_sec + 0.5:
            raise HTTPException(422, "A scene extends beyond the video duration.")
        previous_end = scene.end_sec

    durations = []
    for index, scene in enumerate(scenes):
        scene_duration = min(body.video_duration_sec, scene.end_sec) - scene.start_sec
        if index > 0:
            scene_duration = max(0.25, scene_duration)
        durations.append(scene_duration)
    # Normalize tiny gaps/overlaps into a continuous sequence based on scene boundaries.
    durations[0] = max(0.25, scenes[0].end_sec - scenes[0].start_sec)
    durations[-1] += max(0.0, body.video_duration_sec - scenes[-1].end_sec)
    if abs(sum(durations) - body.video_duration_sec) > 2.0:
        raise HTTPException(422, "Scene intervals do not cover the requested video duration.")

    with tempfile.TemporaryDirectory(prefix="oaflix-music-") as temp:
        folder = Path(temp)
        generated = []
        async with httpx.AsyncClient(timeout=60.0) as client:
            for index, scene in enumerate(scenes):
                requested = durations[index] + (CROSSFADE_SECONDS if index > 0 else 0.0)
                generated.append(await _ace_generate(
                    client, _scene_prompt(scene, body.style, index, len(scenes)),
                    requested, folder, index,
                ))
        output = folder / "oaflix-adaptive-soundtrack.wav"
        try:
            _render_single_track(generated, durations, output)
        except subprocess.CalledProcessError as exc:
            raise HTTPException(502, f"Audio arrangement failed: {exc.stderr[-1200:] if exc.stderr else 'FFmpeg error'}")
        except RuntimeError as exc:
            raise HTTPException(503, str(exc))
        # Return a single continuous WAV file, not separate scene clips.
        return FileResponse(
            str(output),
            media_type="audio/wav",
            filename="OAFLIX-Adaptive-Soundtrack.wav",
            background=None,
        )
