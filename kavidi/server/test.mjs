// node test.mjs [ws://127.0.0.1:8787] : two owners, guests, comings and goings against a running server
const AT = process.argv[2] ?? "ws://127.0.0.1:8787";
const open = (path) =>
  new Promise((ok) => {
    const ws = new WebSocket(AT + path);
    ws.got = [];
    ws.onmessage = (e) => ws.got.push(e.data);
    ws.onopen = () => ok(ws);
    ws.onclose = (e) => (ws.code = e.code);
    ws.onerror = () => ok(ws);
  });
const until = async (what, f) => {
  for (let i = 0; i < 100; i++) {
    if (f()) return;
    await new Promise((r) => setTimeout(r, 50));
  }
  throw new Error("never: " + what);
};
const code = Array.from({ length: 5 }, () => "BCDFGHJKLMNPQRSTVWXYZ"[Math.floor(Math.random() * 21)]).join("");
const lost = await open(`/room/${code}`);
await until("no such room", () => lost.code === 4004);
let host = await open(`/room/${code}?key=k1`);
const thief = await open(`/room/${code}?key=k2`);
await until("owner's room", () => thief.code === 4009);
const a = await open(`/room/${code}`);
const b = await open(`/room/${code}`);
await until("both arrive", () => host.got.length === 3);
const [na, nb] = host.got.slice(1).map((t) => t.slice(0, -1));
a.send("hello|from a");
await until("a heard", () => host.got.includes(`${na}|hello|from a`));
host.send(`${nb}|only b`);
await until("b heard", () => b.got[0] === "only b");
if (a.got.length) throw new Error("a heard b's message");
host.close();
host = await open(`/room/${code}?key=k1`);
await until("the owner is told who is there", () => host.got[0] === `=${na},${nb}`);
b.close();
await until("b gone", () => host.got.includes(`${nb}-`));
host.send(`${na}-`);
await until("a hung up", () => a.code === 4001);
const c = await open(`/room/${code}`);
host.send("end");
await until("room closed", () => c.readyState >= 2);
const late = await open(`/room/${code}`);
await until("room gone", () => late.code === 4004);
console.log("SERVER OK", code);
process.exit(0);
