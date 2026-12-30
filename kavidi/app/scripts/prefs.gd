extends Node
## Player choices and the unfinished game, kept in user://.

const FILE := "user://kavidi.cfg"
const GAME := "user://game.json"
const BOARDS := {"teak": "Teak", "rosewood": "Rosewood", "marble": "Marble"}
const PIECES := {"disc": "Lotus", "pawn": "Pawn", "coin": "Coin"}
const BACKGROUNDS := {"mix": "Surprise me", "backwaters": "Backwaters", "fort": "Desert fort", "ghats": "River ghats",
	"mountains": "Mountains", "rooftop": "City rooftop", "fields": "Mustard fields"}

const COLORS := ["red", "yellow", "blue", "green"]      # first to fourth player, always four different ones

var v := {
	"board": "teak", "pieces": "disc", "background": "mix",
	"sound": true, "vibrate": true, "quick_roll": false, "shake_phone": false,
	"board_size": 5, "blitz": false, "arrows": true,
	"players_cpu": 2, "players_friends": 2, "level": 1,
	"nick": "", "phone": "",
	"names": ["Player 1", "Player 2", "Player 3", "Player 4"],
	"colors": COLORS,
}
var _mixed := ""


func _ready() -> void:
	var c := ConfigFile.new()
	if c.load(FILE) == OK:
		for k in v:
			var got = c.get_value("prefs", k, v[k])
			if typeof(got) == typeof(v[k]):
				v[k] = got
	if not BOARDS.has(v.board): v.board = "teak"
	if not PIECES.has(v.pieces): v.pieces = "disc"
	if not BACKGROUNDS.has(v.background): v.background = "mix"
	if not v.board_size in [5, 7]: v.board_size = 5
	if v.colors.size() != 4 or not v.colors.all(func(c): return UI.COLORS.has(c) and v.colors.count(c) == 1):
		v.colors = COLORS
	next_background()


## A random number that lets a phone take its own place again after its line dropped.
func phone_id() -> String:
	if v.phone == "":
		put("phone", Crypto.new().generate_random_bytes(12).hex_encode())
	return v.phone


## Gives player `i` a colour. If someone else has it, the two swap, so no two are ever the same.
func pick_color(i: int, key: String) -> void:
	var c: Array = v.colors.duplicate()
	var other := c.find(key)
	if other >= 0:
		c[other] = c[i]
	c[i] = key
	put("colors", c)


func put(key: String, value) -> void:
	v[key] = value
	var c := ConfigFile.new()
	for k in v:
		c.set_value("prefs", k, v[k])
	c.save(FILE)


## "Surprise me" shows a different place each game.
func next_background() -> void:
	var all := BACKGROUNDS.keys().filter(func(k): return k != "mix" and k != _mixed)
	_mixed = all.pick_random()


func background() -> String:
	return _mixed if v.background == "mix" else v.background


func buzz(ms: int, strength := -1.0) -> void:
	if v.vibrate:
		Input.vibrate_handheld(ms, strength)


func save_game(d: Dictionary) -> void:
	var f := FileAccess.open(GAME, FileAccess.WRITE)
	if f:
		f.store_string(JSON.stringify(d))


func load_game() -> Dictionary:
	if not FileAccess.file_exists(GAME):
		return {}
	var d = JSON.parse_string(FileAccess.get_file_as_string(GAME))
	return d if d is Dictionary and Rules.valid_save(d.get("rules")) else {}


func clear_game() -> void:
	if FileAccess.file_exists(GAME):
		DirAccess.remove_absolute(GAME)
