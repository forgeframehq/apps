extends Node
## Playing together on different phones. One phone hosts the room: it throws the shells, checks every move and
## tells the others. Phones on its Wi-Fi reach it directly; phones anywhere else meet it at SERVER, which only
## passes the messages on (kavidi/server). No account.
##
## Phones talk in small JSON messages over a WebSocket. The host's own screen gets the same messages through
## the same queue, so every phone plays a game the same way.
##   phone to host:  hi {v, id, name, color}   color {key}   throw   move {piece}   sync   bye   pong
##   host to phones: room {you, members, size, blitz, code, playing}   game {rules, players}
##                   throw {s, faces, was}   move {s, piece, value}   no {why}   end   ping

signal room_changed                # the list of players or the game choice
signal game_opened(rules: Rules, players: Array, pending: int)   # pending: thrown, not moved yet
signal closed(why: String)         # out of the room; "" when it was our own choice
signal link_changed(ok: bool)      # the host can or cannot be reached just now
signal nearby_changed
signal game_missed                 # our line was away until after the end of the game

const SERVER := "wss://kavidi.forgeframehq.workers.dev"
const VERSION := 1                 # phones with different numbers cannot play together
const PORT := 47777
const FIND_PORT := 47778
const LETTERS := "BCDFGHJKLMNPQRSTVWXYZ"   # no vowels, so a code never spells a word
const QUIET_MS := 20000            # a phone silent this long is away: the computer plays for it
const PALETTE := ["red", "yellow", "blue", "green", "purple", "black"]

var in_room := false
var hosting := false
var playing := false               # this phone has a game from the room open
var me := 0                        # our member number
var code := ""                     # "" while the host is still finding out whether it has internet
var online := false                # the code works from anywhere, not only on this Wi-Fi
var members: Array = []            # [{n, name, color, on}] in seat order; 0 is the host
var board_size := 5
var blitz := false
var nearby := {}                   # address -> {name, code, count, playing, at}

var test_address := ""             # tests run on computers that may have no Wi-Fi

var server := SERVER

var _relay: WebSocketPeer          # host: the line to SERVER
var _relay_code := ""
var _relay_key := ""
var _relay_try := 0
var _relay_up := false
var _made := 0                     # when the room was opened

var _queue: Array[Dictionary] = [] # throws and moves this phone still has to show
var _peers := []                   # host: [{ws, n (-1 until hello), heard, since}]
var _ids := {}                     # host: member number -> the phone's own id
var _next_n := 1
var _server: TCPServer
var _table: Table                  # host: the real game
var _games := 0
var _shout: PacketPeerUDP          # host tells the network about the room
var _ears: PacketPeerUDP           # the join page listens for rooms
var _awake := 1.0
var _tick := 0.0
var _beat := 0
var _auto := 0.0
var _ws: WebSocketPeer             # joined: the line to the host
var _addr := ""
var _hello := false
var _trying := 0                   # when the present attempt began
var _heard := 0
var _welcome := false              # the host has let us in at least once
var _lost_at := 0


func _ready() -> void:
	process_mode = PROCESS_MODE_ALWAYS


## Milliseconds this app has been awake: while a phone sleeps nobody grows late.
func _ms() -> int:
	return int(_awake * 1000.0)


func my_name() -> String:
	return Prefs.v.nick


func seat_of(n: int) -> int:
	for i in members.size():
		if members[i].n == n:
			return i
	return -1


func host_name() -> String:
	return members[0].name if members.size() else "the host"


# --- the room code: the host's address on the Wi-Fi, in letters -----------

static func code_for(ip: String) -> String:
	var p := ip.split(".")
	if p.size() != 4:
		return ""
	var a := int(p[0])
	var b := int(p[1])
	var low := int(p[2]) * 256 + int(p[3])
	if a == 192 and b == 168:
		return _spell(low * 2 + _check(low, 2), 4)
	var v := -1
	if a == 10:
		v = b * 65536 + low
	elif a == 172 and b >= 16 and b < 32:
		v = 16777216 + (b - 16) * 65536 + low
	return "" if v < 0 else _spell(v * 4 + _check(v, 4), 6)


## What to join for a code: a Wi-Fi address, the code itself for an online room, or "" if it is no code.
static func address_of(text: String) -> String:
	var t := text.strip_edges().to_upper()
	if t.length() == 5 and Array(t.split("")).all(func(c): return c in LETTERS):
		return t       # an online room is reached by its code
	if not t.length() in [4, 6]:
		return ""
	var many := int(pow(LETTERS.length(), t.length()))
	var v := 0
	for c in t:
		var i := LETTERS.find(c)
		if i < 0:
			return ""
		v = v * LETTERS.length() + i
	v = posmod((v - 40487) * _undo(10007, many), many)
	var k := 2 if t.length() == 4 else 4
	var n := v / k
	if v % k != _check(n, k):
		return ""
	if k == 2:
		return "" if n > 65535 else "192.168.%d.%d" % [n / 256, n % 256]
	if n < 16777216:
		return "10.%d.%d.%d" % [n / 65536, n / 256 % 256, n % 256]
	n -= 16777216
	return "" if n >= 1048576 else "172.%d.%d.%d" % [16 + n / 65536, n / 256 % 256, n % 256]


static func _check(v: int, k: int) -> int:
	return (v / 256 * 3 + v % 256 * 5 + v / 3) % k


## Mixed up a little, so neighbouring addresses do not get look-alike codes.
static func _spell(v: int, n: int) -> String:
	var many := int(pow(LETTERS.length(), n))
	v = (v * 10007 + 40487) % many
	var out := ""
	for i in n:
		out = LETTERS[v % LETTERS.length()] + out
		v /= LETTERS.length()
	return out


## The number that multiplies `a` back to 1, counting in circles of `m`.
static func _undo(a: int, m: int) -> int:
	var r := [m, a]
	var t := [0, 1]
	while r[1] != 0:
		var q: int = r[0] / r[1]
		r = [r[1], r[0] - q * r[1]]
		t = [t[1], t[0] - q * t[1]]
	return posmod(t[0], m)


## This phone's address on the Wi-Fi (or on its own hotspot), never the mobile data one.
func wifi_address() -> String:
	var best := test_address
	var score := 0
	for card in IP.get_local_interfaces():
		var n: String = str(card.name).to_lower()
		if n.begins_with("lo") or n.begins_with("tun") or n.begins_with("rmnet") or n.begins_with("ccmni") or n.begins_with("dummy"):
			continue
		var likely := 4 if ["wlan", "swlan", "ap", "softap", "en", "eth", "wi"].any(func(k): return n.begins_with(k)) else 0
		for a in card.addresses:
			if code_for(a) == "":
				continue
			var s := likely + (2 if a.begins_with("192.168.") else 1)
			if s > score:
				score = s
				best = a
	return best


# --- hosting --------------------------------------------------------------

## Opens a room on this phone, for its Wi-Fi and (if there is internet) for everywhere.
func host() -> void:
	leave()
	hosting = true
	in_room = true
	me = 0
	board_size = Prefs.v.board_size
	blitz = Prefs.v.blitz
	members = [{"n": 0, "name": my_name(), "color": Prefs.v.colors[0], "on": true}]
	_made = _ms()
	_addr = wifi_address()
	if _addr:
		_server = TCPServer.new()
		if _server.listen(PORT) != OK:
			_server = null
			_addr = ""
	if _addr:
		_shout = PacketPeerUDP.new()
		_shout.set_broadcast_enabled(true)
	_relay_code = ""
	_open_relay()


func _open_relay() -> void:
	if _relay_code == "":
		for i in 5:
			_relay_code += LETTERS[randi() % LETTERS.length()]
		_relay_key = Crypto.new().generate_random_bytes(12).hex_encode()
	_relay = WebSocketPeer.new()
	_relay_try = _ms()
	_relay_up = false
	_relay.connect_to_url("%s/room/%s?key=%s" % [server, _relay_code, _relay_key])


## Keeps the line to the server, and turns what comes along it into guests like those on the Wi-Fi.
func _relay_tick() -> void:
	_relay.poll()
	var st := _relay.get_ready_state()
	if st == WebSocketPeer.STATE_OPEN:
		if not _relay_up:
			_relay_up = true
			_relay.set_no_delay(true)
		while _relay.get_available_packet_count() > 0:
			_from_relay(_relay.get_packet().get_string_from_utf8())
	elif _ms() - _relay_try > (3000 if st == WebSocketPeer.STATE_CLOSED else 12000):
		if not online and _relay.get_close_code() == 4009:
			_relay_code = ""       # another room has this code
		_open_relay()
	if code == "" and _ms() - _made > 7000:
		code = code_for(_addr)     # no internet: this Wi-Fi only
		if code == "":
			_quit("This phone has no internet and no Wi-Fi. Connect it and try again.")
		else:
			_tell_room()


func _from_relay(text: String) -> void:
	if text.begins_with("="):
		var there := text.substr(1).split(",", false)
		for p in _peers:
			if p.ws is Relayed and not str(p.ws.n) in there:
				p.ws.state = WebSocketPeer.STATE_CLOSED
		for n in there:
			_relay_guest(int(n))
		if not online:
			online = true
			code = _relay_code
			_tell_room()
			return
		# our line was away: whatever was said meanwhile is lost, so show these guests the present
		for p in _peers:
			if p.ws is Relayed and p.n >= 0:
				_send(p.ws, _room_message(p.n))
				if _table:
					_send(p.ws, _game_message())
		return
	var at := 0
	while at < 9 and text.substr(at, 1).is_valid_int():
		at += 1
	if at == 0:
		return
	var n := int(text.left(at))
	match text.substr(at, 1):
		"+":
			_relay_guest(n)
		"-":
			_relay_guest(n).state = WebSocketPeer.STATE_CLOSED
		"|":
			_relay_guest(n).inbox.append(text.substr(at + 1).to_utf8_buffer())


func _relay_guest(n: int) -> Relayed:
	for p in _peers:
		if p.ws is Relayed and p.ws.n == n:
			return p.ws
	var r := Relayed.new()
	r.n = n
	r.line = _relay_send
	_peers.append({"ws": r, "n": -1, "heard": _ms()})
	return r


func _relay_send(text: String) -> void:
	if _relay and _relay.get_ready_state() == WebSocketPeer.STATE_OPEN:
		_relay.send_text(text)


## A guest who comes through the server, looking like a WebSocketPeer to the rest of the host's code.
class Relayed:
	var n := 0
	var line: Callable
	var inbox: Array[PackedByteArray] = []
	var state := WebSocketPeer.STATE_OPEN

	func poll() -> void: pass
	func get_ready_state() -> int: return state
	func get_available_packet_count() -> int: return inbox.size()
	func get_packet() -> PackedByteArray: return inbox.pop_front()
	func send_text(t: String) -> void: line.call("%d|%s" % [n, t])
	func close() -> void:
		if state == WebSocketPeer.STATE_OPEN:
			line.call("%d-" % n)
		state = WebSocketPeer.STATE_CLOSED


func set_game(side: int, quick: bool) -> void:
	board_size = side
	blitz = quick
	_tell_room()


func can_start() -> bool:
	return hosting and members.size() >= 2 and members.all(func(m): return m.on)


func start() -> void:
	if members.size() < 2:
		return
	var r := Rules.new(members.size(), board_size, 2 if blitz else 4)
	r.turn = _games % members.size()      # a different player begins each time
	_games += 1
	_table = Table.new(r)
	_auto = 0.0
	_tell_room()
	_everyone(_game_message())


func _game_message() -> Dictionary:
	var list := []
	for i in members.size():
		list.append({"seat": _table.rules.seats[i], "n": members[i].n, "name": members[i].name, "color": members[i].color})
	return {"t": "game", "rules": _table.rules.to_save(), "players": list, "value": _table.value}


func _tell_room() -> void:
	for p in _peers:
		if p.n >= 0:
			_send(p.ws, _room_message(p.n))
	room_changed.emit()


func _room_message(n: int) -> Dictionary:
	return {"t": "room", "you": n, "members": members, "size": board_size, "blitz": blitz, "code": code, "online": online,
		"playing": _table != null and _table.rules.winner < 0}


## To every phone, this one included.
func _everyone(m: Dictionary) -> void:
	var text := JSON.stringify(m)
	for p in _peers:
		if p.n >= 0:
			p.ws.send_text(text)
	_take(JSON.parse_string(text))


func _host_tick(delta: float) -> void:
	while _server and _server.is_connection_available():
		var ws := WebSocketPeer.new()
		var line := _server.take_connection()
		line.set_no_delay(true)
		if ws.accept_stream(line) == OK:
			_peers.append({"ws": ws, "n": -1, "heard": _ms()})
	var now := _ms()
	for p in _peers.duplicate():
		p.ws.poll()
		while p.ws.get_ready_state() == WebSocketPeer.STATE_OPEN and p.ws.get_available_packet_count() > 0:
			p.heard = now
			if p.n >= 0 and not _member(p.n).is_empty() and not _member(p.n).on:
				_back(p)
			var m = JSON.parse_string(p.ws.get_packet().get_string_from_utf8())
			if m is Dictionary:
				_from_phone(p, m)
		if p.ws.get_ready_state() == WebSocketPeer.STATE_CLOSED or (p.n < 0 and now - p.heard > 8000):
			_peers.erase(p)
			_away(p.n)
		elif p.n >= 0 and now - p.heard > QUIET_MS:
			_away(p.n)
	_tick -= delta
	if _tick <= 0:
		_tick = 1.0
		_beat += 1
		for p in _peers:
			if p.n >= 0 and (_beat % 4 == 0 or not p.ws is Relayed):    # the server counts messages, so fewer there
				_send(p.ws, {"t": "ping"})
		if _shout:
			_announce()
	# the computer plays for a phone that is away, at about the pace the others watch
	if _table and _table.rules.winner < 0 and not members[_table.seat_index()].on:
		_auto += delta
		if _auto > (3.6 if _table.value == 0 else 1.0):
			_auto = 0.0
			if _table.value == 0:
				_do_throw()
			else:
				_do_move(_table.rules.choose(_table.rules.seat(), _table.options).piece)
	else:
		_auto = -2.0


func _announce() -> void:
	var text := JSON.stringify({"kavidi": VERSION, "ip": _addr, "code": code, "name": my_name(), "count": members.size(), "playing": _table != null and _table.rules.winner < 0})
	for to in ["255.255.255.255", _addr.substr(0, _addr.rfind(".")) + ".255"]:
		_shout.set_dest_address(to, FIND_PORT)
		_shout.put_packet(text.to_utf8_buffer())


func _member(n: int) -> Dictionary:
	var i := seat_of(n)
	return members[i] if i >= 0 else {}


func _from_phone(p: Dictionary, m: Dictionary) -> void:
	if p.n < 0:
		if m.get("t") == "hi":
			_let_in(p, m)
		return
	match m.get("t"):
		"color":
			_give_color(p.n, str(m.get("key")))
		"throw":
			if _is_turn(p.n) and _table.value == 0:
				_do_throw()
		"move":
			if _is_turn(p.n) and _table.value != 0:
				_do_move(int(m.get("piece", -1)))
		"sync":
			if _table:
				_send(p.ws, _game_message())
		"bye":
			_gone(p)


func _let_in(p: Dictionary, m: Dictionary) -> void:
	var id := str(m.get("id"))
	if int(m.get("v", 0)) != VERSION:
		_refuse(p, "The phones have different versions of Kavidi. Put the newest one on both.")
		return
	for n in _ids:
		if _ids[n] == id and seat_of(n) >= 0:      # a phone that was here before gets its place back
			for q in _peers:
				if q.n == n:
					q.n = -2
					q.ws.close()
			p.n = n
			_back(p)
			if _table:
				_send(p.ws, _game_message())
			return
	if _table and _table.rules.winner < 0:
		_refuse(p, "That room is in the middle of a game. Join when it ends.")
		return
	if members.size() >= 4:
		_refuse(p, "That room is full.")
		return
	p.n = _next_n
	_next_n += 1
	_ids[p.n] = id
	var name_ := clean_name(str(m.get("name")))
	if name_ == "":
		name_ = "Player %d" % (members.size() + 1)
	while members.any(func(x): return x.name == name_):
		name_ = name_.left(12) + " 2" if not name_.ends_with(" 2") else name_.left(-1) + "3"
	members.append({"n": p.n, "name": name_, "color": "", "on": true})
	_give_color(p.n, str(m.get("color")))


func _refuse(p: Dictionary, why: String) -> void:
	_send(p.ws, {"t": "no", "why": why})


## No two players have the same colour. A taken one is not given; a newcomer then gets the first free one.
func _give_color(n: int, key: String) -> void:
	var used := members.filter(func(x): return x.n != n).map(func(x): return x.color)
	var m := _member(n)
	if _table and _table.rules.winner < 0:
		return
	if key in PALETTE and not key in used:
		m.color = key
	elif m.color == "":
		m.color = PALETTE.filter(func(k): return not k in used)[0]
	_tell_room()


func _back(p: Dictionary) -> void:
	_member(p.n).on = true
	_tell_room()


func _away(n: int) -> void:
	var m := _member(n)
	if m.is_empty() or not m.on:
		return
	m.on = false
	_drop_if_idle(n)
	_tell_room()


## Somebody left on purpose.
func _gone(p: Dictionary) -> void:
	var n: int = p.n
	p.n = -2
	p.ws.close()
	_away(n)      # the phone is remembered, so a slip of the finger can be undone by joining again


## Between games an absent player's place is given up; during one the computer keeps it going.
func _drop_if_idle(n: int) -> void:
	if _table == null or _table.rules.winner >= 0:
		members.remove_at(seat_of(n))


func _is_turn(n: int) -> bool:
	return _table != null and _table.rules.winner < 0 and members[_table.seat_index()].n == n


func _do_throw() -> void:
	var s := _table.rules.seat()
	var was := _table.rules.stamp()
	var faces := _table.throw_now()
	_everyone({"t": "throw", "s": s, "faces": faces, "was": was})
	if _table.options.size() == 1:
		_do_move(_table.options[0].piece)


func _do_move(piece: int) -> void:
	var s := _table.rules.seat()
	var value := _table.value
	if _table.move_now(piece):
		_everyone({"t": "move", "s": s, "piece": piece, "value": value})
		if _table.rules.winner >= 0:
			for m in members.duplicate():
				if not m.on:
					members.erase(m)
			_tell_room()


## The game as the host knows it: always up to date, while the screens still show the last throw.
class Table:
	var rules: Rules
	var value := 0                          # thrown and not moved yet
	var options: Array[Dictionary] = []

	func _init(r: Rules) -> void:
		rules = r

	func seat_index() -> int:
		return rules.turn

	func throw_now() -> Array[bool]:
		var faces := rules.throw_shells()
		var v := Rules.value_of(faces)
		options = []
		if rules.busts(v):
			rules.next_turn()
			return faces
		options = rules.moves(rules.seat(), v)
		if options.is_empty():
			if not Rules.throws_again(v):
				rules.next_turn()
		else:
			value = v
		return faces

	func move_now(piece: int) -> bool:
		for m in options:
			if m.piece == piece:
				var ev := rules.play(m, value)
				value = 0
				options = []
				if rules.winner < 0 and not ev.again:
					rules.next_turn()
				return true
		return false


# --- joining --------------------------------------------------------------

func listen(on: bool) -> void:
	nearby = {}
	if _ears:
		_ears.close()
		_ears = null
	if on:
		_ears = PacketPeerUDP.new()
		_ears.set_broadcast_enabled(true)      # on Android this also asks the Wi-Fi chip to let such messages through
		if _ears.bind(FIND_PORT) != OK:
			_ears = null


func join(address: String) -> void:
	leave()
	in_room = true
	_addr = address
	_connect()


func _connect() -> void:
	_ws = WebSocketPeer.new()
	_hello = false
	_trying = _ms()
	_heard = _trying
	_ws.connect_to_url("ws://%s:%d" % [_addr, PORT] if "." in _addr else "%s/room/%s" % [server, _addr])


func _join_tick() -> void:
	var now := _ms()
	_ws.poll()
	var st := _ws.get_ready_state()
	if st == WebSocketPeer.STATE_OPEN:
		if not _hello:
			_hello = true
			_ws.set_no_delay(true)
			_send(_ws, {"t": "hi", "v": VERSION, "id": Prefs.phone_id(), "name": my_name(), "color": Prefs.v.colors[0]})
		while _ws and _ws.get_available_packet_count() > 0:
			_heard = now
			var m = JSON.parse_string(_ws.get_packet().get_string_from_utf8())
			if m is Dictionary:
				_from_host(m)
	if _ws == null:
		return
	var far := not "." in _addr
	var dead := st == WebSocketPeer.STATE_CLOSED or now - (_heard if st == WebSocketPeer.STATE_OPEN else _trying) > (15000 if far else 8000)
	if not dead:
		return
	if far and st == WebSocketPeer.STATE_CLOSED and _ws.get_close_code() in [4003, 4004]:
		_quit("That room is full." if _ws.get_close_code() == 4003 else "%s closed the room." % host_name() if _welcome else "There is no open room with that code.")
		return
	if not _welcome and far:
		_quit("The room could not be reached. Check that this phone has internet.")
		return
	if not _welcome:
		_quit("No room answered. Check that both phones are on the same Wi-Fi and the room is still open.")
		return
	# we were in: keep trying, the host's phone may just have been locked for a moment
	if _lost_at == 0:
		_lost_at = now
		link_changed.emit(false)
	if now - _trying > 1500:
		_ws.close()
		_connect()


func _from_host(m: Dictionary) -> void:
	match m.get("t"):
		"ping":
			_send(_ws, {"t": "pong"})
		"room":
			_welcome = true
			var was_lost := _lost_at > 0
			_lost_at = 0
			for x in m.members:
				x.n = int(x.n)
			me = int(m.you)
			members = m.members
			board_size = int(m.size)
			blitz = m.blitz
			code = str(m.code)
			online = bool(m.get("online"))
			room_changed.emit()
			if was_lost:
				link_changed.emit(true)
				if not m.playing:
					game_missed.emit()
		"no":
			_quit(str(m.get("why")))
		"end":
			_quit("%s closed the room." % host_name())
		_:
			_take(m)


# --- both sides -----------------------------------------------------------

func _process(delta: float) -> void:
	_awake += delta
	if hosting:
		_relay_tick()
	if hosting:
		_host_tick(delta)
	elif _ws:
		_join_tick()
	if _ears:
		_listen_tick()


func _listen_tick() -> void:
	var now := _ms()
	var changed := false
	while _ears.get_available_packet_count() > 0:
		var m = JSON.parse_string(_ears.get_packet().get_string_from_utf8())
		if not m is Dictionary or not m.has("kavidi"):
			continue
		var from := str(m.get("ip", ""))
		if not from.is_valid_ip_address():
			from = _ears.get_packet_ip()
		var row := {"name": clean_name(str(m.get("name"))), "code": str(m.get("code")).left(6), "count": int(m.get("count", 1)), "playing": bool(m.get("playing"))}
		var old: Dictionary = nearby.get(from, {})
		changed = changed or old.is_empty() or old.count != row.count or old.playing != row.playing or old.name != row.name
		row.at = now
		nearby[from] = row
	for a in nearby.keys():
		if now - nearby[a].at > 5000:
			nearby.erase(a)
			changed = true
	if changed:
		nearby_changed.emit()


func _send(ws, m: Dictionary) -> void:
	if ws.get_ready_state() == WebSocketPeer.STATE_OPEN:
		ws.send_text(JSON.stringify(m))


## A message for this phone's own screen.
func _take(m: Dictionary) -> void:
	match m.get("t"):
		"game":
			_queue.clear()
			if not Rules.valid_save(m.get("rules")):
				return
			var r := Rules.from_save(m.rules)
			var list := []
			for p in m.players:
				var mine := int(p.n) == me
				list.append({"seat": int(p.seat), "n": int(p.n), "name": "You" if mine else str(p.name), "mine": mine, "cpu": false, "color": str(p.color)})
			playing = true
			game_opened.emit(r, list, int(m.get("value", 0)))
		"throw", "move":
			_queue.append(m)
			if _queue.size() > 12:
				sync()       # this phone was asleep: jump to the present instead of replaying it all


func has_event() -> bool:
	return not _queue.is_empty()


func next_event() -> Dictionary:
	return _queue.pop_front()


func ask_throw() -> void:
	if hosting:
		if _is_turn(0) and _table.value == 0:
			_do_throw()
	else:
		_send(_ws, {"t": "throw"})


func ask_move(piece: int) -> void:
	if hosting:
		if _is_turn(0) and _table.value != 0:
			_do_move(piece)
	else:
		_send(_ws, {"t": "move", "piece": piece})


func ask_color(key: String) -> void:
	if hosting:
		_give_color(0, key)
	elif _ws:
		_send(_ws, {"t": "color", "key": key})


## Opens the game again as the host knows it.
func sync() -> void:
	_queue.clear()
	if hosting:
		if _table:
			_take(JSON.parse_string(JSON.stringify(_game_message())))
	elif _ws:
		_send(_ws, {"t": "sync"})


func is_on(n: int) -> bool:
	var m := _member(n)
	return not m.is_empty() and m.on


func leave() -> void:
	if hosting:
		for p in _peers:
			_send(p.ws, {"t": "end"})
			p.ws.close()
		_relay_send("end")
		if _relay:
			_relay.close()
	elif _ws:
		_send(_ws, {"t": "bye"})
		_ws.close()
	_clear()


func _quit(why: String) -> void:
	if _ws:
		_ws.close()
	_clear()
	closed.emit(why)


func _clear() -> void:
	_farewell(_peers.map(func(p): return p.ws) + [_ws, _relay].filter(func(w): return w != null))
	_relay = null
	online = false
	_peers = []
	_ids = {}
	_next_n = 1
	_games = 0
	_ws = null
	_table = null
	_queue.clear()
	members = []
	in_room = false
	hosting = false
	playing = false
	_welcome = false
	_lost_at = 0
	code = ""
	if _server:
		_server.stop()
		_server = null
	if _shout:
		_shout.close()
		_shout = null


## Closing takes a moment: the last words are only sent while the line is polled.
func _farewell(lines: Array) -> void:
	for i in 30:
		for ws in lines:
			ws.poll()
		await get_tree().process_frame


static func clean_name(t: String) -> String:
	var out := ""
	for c in t:
		if c.unicode_at(0) >= 32 and c.unicode_at(0) != 127:
			out += c
	return out.strip_edges().left(14)
