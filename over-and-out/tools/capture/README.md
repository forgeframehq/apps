# Copying a movement from a video clip onto the batter

Used for the first cover drive (`game/dev/capture/drive.json`). Nothing here is posed by hand. The clips themselves stay out of the repo.

1. Split the clip into frames (`<clip>/%04d.jpg`). `track.py <clip>` finds the body in each frame (MediaPipe Pose, heavy model).
2. `bat.py` finds the bat by the colour of the wood.
3. `fit.py` fits one 3D skeleton with our batter's bone lengths to all frames at once: planted feet, smooth, both hands on the bat.
4. `retarget.py` turns that into the numbers `Poser` takes; copy `drive.json` and `off.json` to `game/dev/capture/`.
5. `game/dev/shot.gd` plays it on the batter and films it; add `log` as the last argument to list sudden jumps. `mix.py` joins the film.

Read off the clip by eye, so to be redone for each clip: which way the tip of the bat points in depth (`kz` in `fit.py`), the place of the hands
where the head hides them, the contact frame (68), and the small bat roll and extra shoulder turn in `retarget.py`.

A good clip: camera still and side-on to the chest, whole body and bat in the picture all the time, tight dark clothes on a plain light background,
bat that keeps its shape, and a stance before the step.
