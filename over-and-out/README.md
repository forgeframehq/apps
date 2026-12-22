# Over & Out

An original one-over batting game for Android: chase a target in six balls with two wickets in hand. Godot 4.7.2, GDScript, landscape, works offline.
Every team, player, sponsor and ground is made up. Nothing here comes from any other cricket game.

## Playing
Left thumb: joystick moves the batter in the crease. Right thumb: swipe where the ball should go as it arrives; tap to block. LOFT hits over the field.
Two cameras: Batter's end (default) and TV. Three bowling speeds.

## Code (`game/scripts`)
| File | What |
|---|---|
| `match.gd` | one ball after another: run-up, flight, contact, fielding, cameras, and the self-playing test |
| `rules.gd` | the cricket itself, no graphics: bowler's choice, stroke choice, timing, fielding, LBW and bowled |
| `ball.gd` | flight, swing, bounce and roll, worked out ahead of time |
| `poser.gd`, `moves.gd` | two-bone IK, and every hand-posed movement as keys. The bat is aimed at the real contact point |
| `player.gd` | one cricketer: kit, gear, running | 
| `ground.gd`, `hud.gd`, `sfx.gd` | the ground and crowd, the screen, the sounds |

Axes: batter at -Z, bowler at +Z, a right-hander's off side is -X. In the batter's own space +X is the bowler and +Z the off side.

## Testing
```bash
godot --headless --path game --script res://dev/sim.gd                       # ball accuracy and scoring balance
godot --headless --path game --fixed-fps 60 -- --auto=/tmp/h --seed=4 --sloppy=0.07     # plays an over with simulated touches
xvfb-run godot --path game --resolution 1600x720 --fixed-fps 60 -- --auto=/tmp/shots    # the same, saving pictures (add --cam=0 for TV)
xvfb-run godot --path game --resolution 1600x720 --script res://dev/poses.gd -- /tmp drive cut bowl   # contact sheets of movements
```

## Building
`build.sh` makes the APK in about 20 seconds, no Gradle. The signing key is in the project's private files, never here.

## Remaking the art (`tools/`)
`build_player.py` (body, clothes, gear, skin), `build_gear.py` (bat), `make_kits.py`, `make_boards.py`, `make_sky.py`, `make_sounds.py`. Needs `pip install bpy numpy scipy pillow`.

## Where things come from
- Body shape, skeleton, skin weights: MakeHuman/MPFB assets, CC0 (github.com/makehumancommunity/mpfb2).
- Run, jog, walk, idle clips: Quaternius Universal Animation Library, CC0. Trees: Quaternius Stylized Nature MegaKit, CC0.
- Sky: Poly Haven "Kloofendal 48d Partly Cloudy", CC0.
- Font: Barlow Condensed, SIL Open Font License (`game/art/OFL.txt`).
- Clothes, helmet, pads, gloves, bat, ground, stands, kits, sounds, cricket movements: made for this game.
