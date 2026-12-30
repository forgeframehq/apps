// Kavidi's meeting place. The phone that makes a room runs the game (app/scripts/net.gd); this only passes
// messages between that phone and its guests, so it knows nothing about names, throws or moves and stores
// nothing but the room's owner key.
//
//   /room/CODE?key=K   WebSocket for the phone that made the room (it may come back with the same key)
//   /room/CODE         WebSocket for a guest
//
// Guests talk plain messages. The owner's messages carry the guest's number: "3|{...}". The owner also gets
// "=3,5" (who is there) on connecting, "3+" when guest 3 arrives and "3-" when it is gone, and sends "3-" to hang up on it or "end" to close the room.

// The owner's phone makes up the code: five letters, no vowels. (Wi-Fi codes have 4 or 6.)
const CODE = /^\/room\/([B-DF-HJ-NP-TV-Z]{5})$/;
const DAY = 24 * 3600 * 1000;
const MOST = 8; // connections beside the owner's: three guests, some still shaking off a dead line

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    const m = url.pathname.match(CODE);
    if (!m) return new Response("Kavidi, a ForgeFrame game. Rooms meet here.");
    if (req.headers.get("Upgrade") !== "websocket") return new Response("expected a websocket", { status: 426 });
    return env.ROOMS.get(env.ROOMS.idFromName(m[1])).fetch(req);
  },
};

export class Room {
  constructor(ctx) {
    this.ctx = ctx;
  }

  async fetch(req) {
    const [client, server] = Object.values(new WebSocketPair());
    const key = new URL(req.url).searchParams.get("key");
    const owner = await this.ctx.storage.get("owner");
    const refuse = (code) => {
      server.accept();
      server.close(code, "");
      return new Response(null, { status: 101, webSocket: client });
    };
    if (key) {
      if (owner && owner !== key) return refuse(4009); // somebody else's room: make another code
      if (!owner) {
        await this.ctx.storage.put("owner", key.slice(0, 64));
        await this.ctx.storage.setAlarm(Date.now() + DAY);
      }
      for (const old of this.ctx.getWebSockets("owner")) old.close(4000, "");
      this.ctx.acceptWebSocket(server, ["owner"]);
      server.send("=" + this.guests().map((g) => g.deserializeAttachment()).join(","));
    } else {
      if (!owner) return refuse(4004); // no such room
      const taken = this.guests().map((g) => g.deserializeAttachment());
      if (taken.length >= MOST) return refuse(4003);
      const n = Math.max(0, ...taken) + 1 + Math.floor(Math.random() * 1000); // a number that was not used just before
      this.ctx.acceptWebSocket(server, ["guest", `g${n}`]);
      server.serializeAttachment(n);
      this.toOwner(`${n}+`);
    }
    return new Response(null, { status: 101, webSocket: client });
  }

  guests() {
    return this.ctx.getWebSockets("guest").filter((g) => g.readyState === WebSocket.OPEN);
  }

  toOwner(text) {
    for (const o of this.ctx.getWebSockets("owner")) if (o.readyState === WebSocket.OPEN) o.send(text);
  }

  async webSocketMessage(ws, msg) {
    if (typeof msg !== "string" || msg.length > 16384) return ws.close(1009, "");
    if (!this.ctx.getTags(ws).includes("owner")) return this.toOwner(`${ws.deserializeAttachment()}|${msg}`);
    if (msg === "end") return this.end();
    const m = msg.match(/^(\d{1,9})([|-])/);
    if (!m) return;
    for (const g of this.ctx.getWebSockets(`g${m[1]}`)) {
      if (g.readyState !== WebSocket.OPEN) continue;
      if (m[2] === "-") g.close(4001, "");
      else g.send(msg.slice(m[0].length));
    }
  }

  webSocketClose(ws, code) {
    if (this.ctx.getTags(ws).includes("guest")) this.toOwner(`${ws.deserializeAttachment()}-`);
    try {
      ws.close(code === 1005 || code === 1006 ? 1000 : code, "");
    } catch {}
  }

  webSocketError(ws) {
    this.webSocketClose(ws, 1000);
  }

  async end() {
    for (const s of this.ctx.getWebSockets()) s.close(4004, "");
    await this.ctx.storage.deleteAlarm();
    await this.ctx.storage.deleteAll();
  }

  // a forgotten room is cleared a day later, unless its owner is still there
  async alarm() {
    if (this.ctx.getWebSockets("owner").length) await this.ctx.storage.setAlarm(Date.now() + DAY);
    else await this.end();
  }
}
