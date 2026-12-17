import sys
from pathlib import Path
from unittest.mock import patch

import pytest

sys.path.insert(0, str(Path(__file__).parent))
import app


def scene(start, end, summary, mood="cinematic", intensity=5):
    return app.Scene(
        start_sec=start,
        end_sec=end,
        visual_summary=summary,
        mood=mood,
        intensity=intensity,
    )


def test_scene_durations_cover_one_continuous_video():
    scenes = [
        scene(0, 12, "A lone figure walks through a rainy street", "mysterious", 2),
        scene(12, 27, "Two characters reunite at a station", "emotional", 5),
        scene(27, 42, "A chase through a collapsing building", "urgent", 9),
    ]
    assert app._continuous_scene_durations(scenes, 42) == [12, 15, 15]


def test_small_scene_detection_gap_is_absorbed_without_a_silent_gap():
    scenes = [
        scene(0, 10, "A quiet house at night"),
        scene(10.3, 20, "A door suddenly opens"),
    ]
    assert app._continuous_scene_durations(scenes, 20) == [10, 10]


def test_rejects_scene_timeline_with_large_gap():
    scenes = [
        scene(0, 8, "A quiet house at night"),
        scene(10, 20, "A door suddenly opens"),
    ]
    with pytest.raises(app.HTTPException):
        app._continuous_scene_durations(scenes, 20)


def test_rejects_timeline_that_does_not_reach_video_end():
    scenes = [scene(0, 15, "A person runs through a forest")]
    with pytest.raises(app.HTTPException):
        app._continuous_scene_durations(scenes, 20)


def test_scene_prompt_preserves_shared_score_identity_and_scene_mood():
    prompt = app._scene_prompt(
        scene(0, 10, "A hero enters a dark room", "tense and uncertain", 8),
        "cinematic orchestral score",
        0,
        3,
    )
    assert "ONE continuous cinematic film score" in prompt
    assert "tense and uncertain" in prompt
    assert "Intensity 8 out of 10" in prompt


def test_ffmpeg_filter_uses_crossfade_between_sections():
    files = [Path("first.wav"), Path("second.wav"), Path("third.wav")]
    with patch.object(app.shutil, "which", return_value="/usr/bin/ffmpeg"), \
         patch.object(app.subprocess, "run") as run:
        app._render_single_track(files, [12.0, 15.0, 15.0], Path("out.wav"))
    command = run.call_args.args[0]
    graph = command[command.index("-filter_complex") + 1]
    assert "acrossfade=d=" in graph
    assert graph.count("acrossfade=") == 2
    assert "atrim=0:42.000" in graph
