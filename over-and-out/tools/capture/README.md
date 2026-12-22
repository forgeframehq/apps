# Copying a movement from a video clip onto the batter

Used for the cover drive and the straight drive (`game/dev/capture/`). Nothing here is posed by hand. The clips themselves stay out of the repo.

1. Split the clip into frames (`<clip>/%04d.jpg`). `track.py <clip>` finds the body in each frame (MediaPipe Pose, heavy model).
2. `bat.py` finds the bat by the colour of the wood.
3. `fit.py` fits one 3D skeleton with our batter's bone lengths to all frames at once: planted feet, smooth, both hands on the bat.
4. `retarget.py` turns that into the numbers `Poser` takes; copy `<shot>.json` and `<shot>_view.json` to `game/dev/capture/`.
5. `game/dev/shot.gd` plays it on the batter and films it; add `log` as the last argument to list sudden jumps. `mix.py` joins the film.

What has to be read off each clip by eye is in `shots.py`: the contact frame, when the front foot lands, which way the tip of the bat points
in depth, where the head hides the hands, and small corrections to the bat's roll and the shoulders. Run `fit.py <clip>` and `retarget.py <clip>`.
Set `SHOT=<shot>` for every run of `shot.gd`; without it the cover drive plays. `gamewide` is the game's fixed camera (landscape, high behind the bowler's end).

A good clip: camera still and side-on to the chest, whole body and bat in the picture all the time, tight dark clothes on a plain light background,
bat that keeps its shape, and a stance before the step.
