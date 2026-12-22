# Over & Out

An original one-over cricket game for Android. Bat an over, bowl an over, or play a full match of one over each. Godot 4.7.2, GDScript, landscape, works offline.
Every team, player, sponsor and ground is made up. Nothing here comes from any other cricket game. What we learned by watching is in `docs/study.md`.

## Playing
**Batting.** Left thumb: joystick moves the batter in the crease; once the ball is coming, forward or back picks the foot. Right thumb: swipe where the ball should go as the closing ring meets the small one; tap to block. LOFT hits over the field.
**Bowling.** Joystick aims, five kinds of ball, three field settings. Press BOWL, then tap when the closing ring meets the target: early goes full, late goes short, far too late is a no ball.
**Practice** has no end, a choice of length, and "Suit my timing", which shifts the timing window to the player and phone.

## Code (`game/scripts`)
| File | What |
|---|---|
| `match.gd` | one ball after another: run-up, flight, contact, fielding, cameras, and the live pictures behind the menus |
| `rules.gd` | the cricket itself, no graphics: every ball, footwork, stroke choice, timing, fields, LBW and bowled |
| `ai.gd` | the computer's batter |
| `ball.gd` | flight, swing, bounce and roll, worked out ahead of time |
| `poser.gd`, `moves.gd` | two-bone IK, and every hand-posed movement as keys. The bat is aimed at the real contact point |
| `player.gd` | one cricketer and the four teams; kits are coloured by `art/squad.gdshader` using a mask per model |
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
`build_player.py` (skeleton, body and gloves), `build_squad.py` (fits the Meshy cricketers to that skeleton), `game/dev/art.gd` (menu pictures), `build_gear.py` (bat), `make_kits.py`, `make_boards.py`, `make_sky.py`, `make_sounds.py`. Needs `pip install bpy numpy scipy pillow`.

## Where things come from
- Batter: "cricketer" by rg763652 on the Meshy community, CC0 (meshy.ai/posts/01a14ff6-e436-71bf-a4c9-5ec12102a9d8). Bowler, fielder, keeper and umpire: generated for this game with Meshy on a paid plan; made-up people. Re-coloured, reduced and rigged here.
- Body shape, skeleton, skin weights: MakeHuman/MPFB assets, CC0 (github.com/makehumancommunity/mpfb2).
- Run, jog, walk, idle clips: Quaternius Universal Animation Library, CC0. Trees: Quaternius Stylized Nature MegaKit, CC0.
- Sky: Poly Haven "Kloofendal 48d Partly Cloudy", CC0.
- Font: Barlow Condensed, SIL Open Font License (`game/art/OFL.txt`).
- Batting gloves, bat, ground, stands, kits, sounds, cricket movements: made for this game.
