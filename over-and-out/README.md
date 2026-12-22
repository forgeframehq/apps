# Over & Out

An original one-over cricket game for Android. Bat an over, bowl an over, or play a full match of one over each. Godot 4.7.2, GDScript, landscape, works offline.
Every team, player, sponsor and ground is made up. Nothing here comes from any other cricket game. What we learned by watching is in `docs/study.md`.

## Playing
**Batting (0.3 is batting only, seen from behind the batter).** Left thumb: the joystick moves the batter in the crease, then aims once the ball is on its way. Right thumb: DRIVE along the ground or LOFT over the field, pressed when the timing bar is on the bright green.
Bowling, the full match and replays are paused until the batting is right; their code is still here.

## Code (`game/scripts`)
| File | What |
|---|---|
| `match.gd` | one ball after another: run-up, flight, contact, fielding, cameras, and the live pictures behind the menus |
| `rules.gd` | the cricket itself, no graphics: every ball, footwork, stroke choice, timing, fields, LBW and bowled |
| `ai.gd` | the computer's batter |
| `ball.gd` | flight, swing, bounce and roll, worked out ahead of time |
| `poser.gd`, `moves.gd` | two-bone IK, and every hand-posed movement as keys. The bat is aimed at the real contact point |
| `cricketer.gd` | dresses the one shared model: which items are worn, build, face, skin, hair, kit colours, name and number. `near` is the batter you play as, `far` everyone else |
| `player.gd` | one cricketer in the game: the four teams, who is who, which stance they use (`taps`), and moving between poses |
| `ground.gd`, `hud.gd`, `sfx.gd` | the ground and crowd, the screen, the sounds |

Axes: batter at -Z, bowler at +Z, a right-hander's off side is -X. In the batter's own space +X is the bowler and +Z the off side.

## Testing
```bash
godot --headless --path game --script res://dev/sim.gd            # ball accuracy and scoring balance when you bat
godot --headless --path game --script res://dev/sim_bowl.gd       # how the computer bats against good and bad bowling
godot --headless --path game --fixed-fps 60 -- --auto=/tmp/h --mode=bowl --seed=4 --sloppy=0.05      # plays with simulated touches (dev/pilot.gd); mode: bat bowl full nets menus
xvfb-run godot --path game --resolution 1600x720 --fixed-fps 60 -- --auto=/tmp/shots --mode=bat       # the same, saving pictures
xvfb-run godot --path game --resolution 1600x720 --script res://dev/poses.gd -- /tmp drive cut bowl   # contact sheets of movements
```
The APK itself on an Android emulator: put it in `release/`, change `tests/emulator-run.txt` and push; pictures come back on the `over-and-out-device` release. Change `release/publish.txt` to put it on the download link. Take the APK out of the branch before merging to `main`.

## Building
`build.sh` makes the APK in about 20 seconds, no Gradle. The signing key is in the project's private files, never here.

## Remaking the art (`tools/`)
**Players** (`tools/cricketer`): one skeleton and separate items, made in order: `rig.py`, `body.py`, `clothes.py` (cloth simulation), `garment.py`, `gear.py` (helmet, cap, hat, pads, gloves, shoes), `export.py` (shading, weights, clips, `SIZE=far` for the light version). Also `build_gear.py` (bat), `make_kits.py`, `make_boards.py`, `make_sky.py`, `make_sounds.py`.
Look at the result with `game/dev/parts.gd` (studio pictures), `reel.gd` (films shots), `wrists.gd` (prints how far each wrist bends and where the Vs of the grip point) and `tune.gd` (searches for easier poses).
Needs `pip install bpy numpy scipy pillow`.

## Where things come from
- Players, kit and gear: made for this game with the tools above. The Meshy models used in 0.2 (`models/squad.glb`, `models/player.glb`, `art/sq_*`) are no longer in the APK.
- Body shape, skeleton, skin weights: MakeHuman/MPFB assets, CC0 (github.com/makehumancommunity/mpfb2).
- Run, jog, walk, idle clips: Quaternius Universal Animation Library, CC0. Trees: Quaternius Stylized Nature MegaKit, CC0.
- Sky: Poly Haven "Kloofendal 48d Partly Cloudy", CC0.
- Font: Barlow Condensed, SIL Open Font License (`game/art/OFL.txt`).
- Batting gloves, bat, ground, stands, kits, sounds, cricket movements: made for this game.
