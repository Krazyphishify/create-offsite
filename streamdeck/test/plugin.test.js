"use strict";
const { test, beforeEach, afterEach } = require("node:test");
const assert = require("node:assert/strict");
const http = require("node:http");
const { cleanAddress, wrap, short, draw, Plugin } = require("../com.krazyphish.offsite.sdPlugin/plugin.js");

let server, address, calls, answers, state, plugin, sent;
const wait = ms => new Promise(r => setTimeout(r, ms));
const ACTION = "com.krazyphish.offsite.";

beforeEach(async () => {
	calls = []; answers = {}; sent = [];
	state = {
		player: "Steve", addresses: ["Home"], sharedAddresses: ["Depot"], low: [],
		switches: [{ id: "gate", name: "Front gate", on: false, loaded: true }, { id: "b", name: "Bridge", on: true, loaded: true, from: "Alex" }],
		sensors: [{ id: "tank", name: "Lava tank", loaded: true, strength: 11 }],
		stocks: [{ id: "main", name: "Main" }],
		saved: [{ id: "weekly", name: "Weekly cogs", address: "Workshop", stock: "main", items: [] }],
		trains: [{ id: "ore", name: "Ore Express", speed: 1, derailed: false, to: "Smelter", distance: 1240, schedule: "running" }, { id: "rust", name: "Rusty", speed: 0, derailed: false, schedule: "none" }],
	};
	server = http.createServer((request, response) => {
		let body = "";
		request.on("data", d => body += d).on("end", async () => {
			const path = request.url, json = body ? JSON.parse(body) : undefined;
			calls.push({ path, body: json, token: request.headers.authorization });
			let [status, answer] = answers[path] ? await answers[path](json) : [200, {}];
			if (!answers[path] && path !== "/api/link" && request.headers.authorization !== "Bearer T") [status, answer] = [401, { error: "This phone isn't linked" }];
			else if (!answers[path] && path === "/api/state") answer = structuredClone(state);
			else if (!answers[path] && path === "/api/stock") answer = { status: "ok", items: [{ key: "iron#1", name: "Iron Ingot", count: 12840, min: 20000, icon: "i" }, { key: "cog#1", name: "Cogwheel", count: 640 }] };
			else if (!answers[path] && path === "/api/icons") answer = { i: "UE5H" };
			else if (!answers[path] && path === "/api/link") [status, answer] = json.code === "GOOD" ? [200, { token: "T" }] : [403, { error: "That code is wrong or has expired." }];
			response.writeHead(status, { "Content-Type": "application/json" }).end(JSON.stringify(answer));
		});
	});
	await new Promise(r => server.listen(0, "127.0.0.1", r));
	address = "http://127.0.0.1:" + server.address().port;
	plugin = new Plugin(m => sent.push(structuredClone(m)));
	plugin.uuid = "P";
});
afterEach(() => { server.closeAllConnections(); server.close(); });

const link = () => plugin.receive({ event: "didReceiveGlobalSettings", payload: { settings: { address, token: "T" } } });
const appear = (context, kind, settings) => plugin.receive({ event: "willAppear", context, action: ACTION + kind, payload: { settings } });
const press = context => plugin.receive({ event: "keyDown", context });
const image = context => decodeURIComponent(sent.findLast(m => m.event === "setImage" && m.context === context).payload.image);
const events = (event, context) => sent.filter(m => m.event === event && m.context === context).length;
const posts = path => calls.filter(c => c.path === path).map(c => c.body);
const report = () => sent.findLast(m => m.event === "sendToPropertyInspector").payload;

test("addresses", () => {
	assert.equal(cleanAddress("offsite.example.com"), "https://offsite.example.com");
	assert.equal(cleanAddress(" https://offsite.example.com/#stock "), "https://offsite.example.com");
	assert.equal(cleanAddress("192.168.1.28:25590"), "http://192.168.1.28:25590");
	assert.equal(cleanAddress("localhost:25590/"), "http://localhost:25590");
	assert.equal(cleanAddress("http://offsite.example.com"), "http://offsite.example.com");
	for (const bad of ["", "  ", undefined, "https://", "not an address"]) assert.equal(cleanAddress(bad), null);
});

test("names and numbers fit on a key", () => {
	assert.deepEqual(wrap("Front gate", 12, 2), ["Front gate"]);
	assert.deepEqual(wrap("Main storage door", 12, 2), ["Main storage", "door"]);
	assert.deepEqual(wrap("one two three four five six seven", 12, 2), ["one two", "three four…"]);
	assert.deepEqual(wrap("Supercalifragilistic", 12, 2), ["Supercalifra", "gilistic"]);
	assert.deepEqual(wrap("", 12, 2), [""]);
	assert.deepEqual([0, 9999, 10000, 12890, 999999, 1000000, 1e9].map(short), ["0", "9999", "10k", "12.8k", "999.9k", "1M", "∞"]);
	assert.match(draw.message("<b>&\"", ""), /&#60;b&#62;&#38;&#34;/);
});

test("linking with a code", async () => {
	await appear("k", "switch", {});
	assert.match(image("k"), /Not linked/);
	await plugin.receive({ event: "sendToPlugin", context: "k", payload: { type: "link", address: "", code: "GOOD" } });
	assert.match(report().error, /address first/);
	await plugin.receive({ event: "sendToPlugin", context: "k", payload: { type: "link", address, code: "BAD" } });
	assert.match(report().error, /wrong or has expired/);
	assert.equal(report().linked, false);
	await plugin.receive({ event: "sendToPlugin", context: "k", payload: { type: "link", address, code: "GOOD" } });
	assert.deepEqual(sent.find(m => m.event === "setGlobalSettings"), { event: "setGlobalSettings", context: "P", payload: { address, token: "T" } });
	assert.deepEqual(report().options, [{ id: "gate", name: "Front gate" }, { id: "b", name: "Bridge (Alex)" }]);
	assert.ok(report().linked && report().player === "Steve" && !report().error);
	assert.ok(!JSON.stringify(report()).includes('"T"'), "the panel never gets the token");
	await plugin.receive({ event: "sendToPlugin", context: "k", payload: { type: "unlink" } });
	assert.equal(posts("/api/unlink").length, 1);
	assert.equal(report().linked, false);
	assert.equal(report().address, address);
});

test("a switch flips, and goes back if it's refused", async () => {
	await link();
	await appear("k", "switch", { id: "gate" });
	assert.match(image("k"), />OFF</);
	answers["/api/switch"] = async () => { assert.match(image("k"), />ON</, "shows at once"); state.switches[0].on = true; return [200, {}]; };
	await press("k");
	assert.deepEqual(posts("/api/switch"), [{ id: "gate", on: true }]);
	assert.match(image("k"), />ON</);
	answers["/api/switch"] = () => [404, { error: "gone" }];
	await press("k");
	assert.match(image("k"), />ON</);
	assert.equal(events("showAlert", "k"), 1);
	delete answers["/api/switch"];
	await plugin.receive({ event: "didReceiveSettings", context: "k", payload: { settings: { id: "gate", press: "on", label: "My gate" } } });
	assert.match(image("k"), /My gate/);
	await press("k");
	assert.deepEqual(posts("/api/switch").at(-1), { id: "gate", on: true }, "always on");
	await plugin.receive({ event: "didReceiveSettings", context: "k", payload: { settings: { id: "gate", press: "off" } } });
	await press("k");
	assert.deepEqual(posts("/api/switch").at(-1), { id: "gate", on: false }, "always off");
});

test("an answer from before a press doesn't undo it", async () => {
	await link();
	await appear("k", "switch", { id: "gate" });
	let answer;
	const old = structuredClone(state);
	answers["/api/state"] = () => new Promise(r => answer = () => r([200, old]));
	const polling = plugin.poll();
	while (!answer) await wait(5);
	const pressing = press("k");
	await wait(50);
	answer();
	await Promise.all([polling, pressing]);
	assert.match(image("k"), />ON</);
});

test("a saved order isn't sent twice by a double press", async () => {
	await link();
	await appear("k", "saved", { id: "weekly" });
	await Promise.all([press("k"), press("k")]);
	await press("k");
	assert.deepEqual(posts("/api/saved/send"), [{ id: "weekly" }]);
	assert.equal(events("showOk", "k"), 1);
	assert.match(image("k"), />Sent</);
	await wait(1600);
	assert.match(image("k"), />Workshop</);
	answers["/api/saved/send"] = () => [409, { error: "There isn't enough in stock." }];
	await press("k");
	assert.equal(events("showAlert", "k"), 1);
	assert.equal(events("showOk", "k"), 1);
});

test("stock shows a count, and only orders when told how", async () => {
	await link();
	await appear("k", "stock", { stock: "main", item: "iron#1", itemName: "Iron Ingot" });
	assert.match(image("k"), />1<[\s\S]*>2<[\s\S]*>\.<[\s\S]*>8<[\s\S]*>k</);
	assert.match(image("k"), /base64,UE5H/);
	assert.match(image("k"), /#ff7a60/, "low");
	await press("k");
	assert.equal(posts("/api/order").length, 0);
	await wait(1600);
	for (const half of [{ amount: "64" }, { address: "Home" }, { amount: "-1", address: "Home" }, { amount: "1.5", address: "Home" }]) {
		await plugin.receive({ event: "didReceiveSettings", context: "k", payload: { settings: { stock: "main", item: "iron#1", ...half } } });
		assert.doesNotMatch(image("k"), /Order/);
	}
	await plugin.receive({ event: "didReceiveSettings", context: "k", payload: { settings: { stock: "main", item: "iron#1", amount: "64", address: " Home " } } });
	assert.match(image("k"), /Order 64/);
	assert.deepEqual(report().addresses, ["Home", "Depot"]);
	assert.deepEqual(report().items.map(i => i.name), ["Cogwheel", "Iron Ingot"]);
	await press("k");
	assert.deepEqual(posts("/api/order"), [{ id: "main", address: "Home", items: [{ key: "iron#1", count: 64 }] }]);
	await appear("none", "stock", { stock: "main", item: "gold#1", itemName: "Gold Ingot" });
	assert.match(image("none"), /Gold Ingot[\s\S]*>0</);
});

test("sensors only show, and trains pause", async () => {
	await link();
	await appear("s", "sensor", { id: "tank" });
	assert.match(image("s"), /11 of 15/);
	await appear("t", "train", { id: "ore" });
	assert.match(image("t"), /Smelter|1240 blocks/);
	assert.match(draw.train("Ore", state.trains[0], true), /Smelter/);
	assert.match(draw.train("Ore", state.trains[0], false), /1240 blocks/);
	await appear("n", "train", { id: "rust" });
	await appear("g", "switch", { id: "missing" });
	assert.match(image("g"), /Gone/);
	calls = [];
	await press("s");
	assert.equal(calls.length, 0);
	state.trains[0].schedule = "pausing";
	await press("t");
	assert.deepEqual(posts("/api/train"), [{ id: "ore", paused: true }]);
	assert.match(draw.train("Ore", state.trains[0], false), /Pausing/);
	await press("t");
	assert.deepEqual(posts("/api/train").at(-1), { id: "ore", paused: false });
	await press("n");
	assert.equal(events("showAlert", "n"), 1);
});

test("an unreachable server, and being unlinked", async () => {
	await link();
	await appear("k", "switch", { id: "gate" });
	answers["/api/state"] = () => [500, {}];
	await plugin.poll();
	assert.match(image("k"), /Front gate[\s\S]*Offline/);
	delete answers["/api/state"];
	await plugin.poll();
	assert.match(image("k"), /Front gate/);
	answers["/api/state"] = () => [401, { error: "This phone isn't linked" }];
	await plugin.poll();
	assert.match(image("k"), /Not linked/);
	assert.deepEqual(sent.findLast(m => m.event === "setGlobalSettings").payload, { address });
	calls = [];
	await plugin.poll();
	await press("k");
	assert.equal(calls.length, 0, "stops asking");
});

test("quiet when nothing is showing or changing", async () => {
	await link();
	assert.equal(calls.length, 0, "no keys, no requests");
	await appear("k", "switch", { id: "gate" });
	const drawn = events("setImage", "k");
	await plugin.poll();
	assert.equal(events("setImage", "k"), drawn, "same picture isn't sent again");
	await plugin.receive({ event: "willDisappear", context: "k" });
	calls = [];
	await plugin.poll();
	assert.equal(calls.length, 0);
});

test("every look has its art", () => {
	const train = { name: "T", speed: 0, derailed: false, schedule: "none" };
	const keys = [draw.message("A", "b"), draw.saved("A", { address: "b" }, true), draw.saved("A", { address: "b" }, false)];
	for (const on of [true, false]) for (const loaded of [true, false]) keys.push(draw.switch("A", { on, loaded }));
	for (const strength of [0, 1, 15, undefined]) keys.push(draw.sensor("A", { loaded: true, strength }));
	for (const min of [0, 9]) for (const picture of [undefined, "UE5H"]) keys.push(draw.stock("A", { count: 5, min }, picture));
	for (const more of [{ derailed: true }, { schedule: "paused" }, { schedule: "pausing" }, { schedule: "running" }, { schedule: "running", to: "B", distance: 5, signal: true }, {}]) keys.push(draw.train("A", { ...train, ...more }));
	assert.equal(new Set(keys).size, keys.length, "they all look different");
	for (const image of keys) assert.doesNotMatch(image, /undefined|NaN/);
});
