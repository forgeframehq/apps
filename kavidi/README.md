# Kavidi

A cowrie board race for Android: throw four shells, bring pieces in from START, go round, turn inside, reach HOME.
2 to 4 players on one phone, or against the computer. Portrait only. Made in Godot 4.8 (GL Compatibility).

- Latest APK: `releases/download/kavidi-latest/Kavidi.apk`. Pictures from the emulator run: the `kavidi-device` release.
- `app/scripts/rules.gd` holds all the rules and the computer player, with nothing about the screen in it.
- `game.gd` runs a turn, `board_view.gd` draws the board and moves, `shells.gd` the 3D tray, `main.gd` every other screen.
- **The result of a throw is decided first.** The shells then replay one of 72 recorded physics throws, each shell turned
  over inside its (symmetrical) body so the right ones land mouth up. Re-record with `app/tools/record_throws.gd`.
- `art/make_art.sh` rebuilds every picture (Blender through `pip install bpy`) from the mockup and `art/grok/`.

## Rules used

One set, the same on both boards (5 x 5 quick, 7 x 7 long). Sudhi asked for no rule switches.

Mouths up 1, 2, 3 = move that many; 4 = move 4; none = move 8. 4, 8 and a capture give another throw. Only a 4
(Chamma) or 8 (Ashta) brings a piece in, one per throw. A third 4 or 8 in a row loses the turn and undoes all three. Crossed squares are safe; nothing else is, and landing on two rivals sends both back. A side must capture once before it may go inside. HOME needs the exact throw.

Classic is 4 pieces each, Blitz 2, on either board with the same rules. Each player picks one of six colours (taking a used one swaps); pieces, START square and arrows follow it.

## Checks

```bash
godot --headless --path app -s tests/test_rules.gd -- 6                                   # whole games on the rules alone
godot --headless --fixed-fps 30 --path app res://tests/play.tscn -- --nosplash 4 5 1      # a whole game by tapping the real screens
app/tests/net.sh godot 5 blitz      # three phones in one room, one of them losing its line; all must see the same game
xvfb-run godot --path app --rendering-driver opengl3 --resolution 540x1200 res://tests/shots.tscn -- --nosplash OUT   # pictures + clipped text check
```

Run the last one at 540x960, 540x1260, 720x960 and 600x700 too before every push that touches a screen. A foldable or tablet
gets the same upright column in the middle with the background filling the sides.

## Several phones

The phone that makes a room runs the game (`app/scripts/net.gd`): it throws the shells, checks every move and plays for anyone who is away. The others reach it in one of two ways, with the same JSON messages:

- **Same Wi-Fi:** straight to TCP 47777 on the host's phone (WebSocket). Rooms are announced by UDP broadcast on 47778 for the list on the join page. Without internet the room code is the host's Wi-Fi address in consonants, 4 letters for 192.168.x.x and 6 for 10.x or 172.16-31.x.
- **Anywhere:** through `server/`, a small Cloudflare Worker with one Durable Object per room that only passes messages on. These codes have 5 letters. It stores nothing but the room's owner key, for a day at most, and stays inside Cloudflare's free plan (a room uses roughly 300 of the 100,000 free requests a day per hour).

Phones must have the same `Net.VERSION`: raise it whenever the messages or the rules change.

Test the server with `cd server && npm ci && npx wrangler dev`, then `node test.mjs` and `app/tests/net.sh godot 5 blitz online`.
