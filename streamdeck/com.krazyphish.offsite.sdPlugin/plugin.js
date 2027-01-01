"use strict";
// Talks to the Stream Deck app on one side and to the Off-Site mod's web server on the other.

const STATE_MS = 2000, STOCK_MS = 4000, LOCK_MS = 1500, TIMEOUT_MS = 8000;
const C = { ground: "#20272a", slot: "#161b1d", text: "#e9ece6", dim: "#a0adad", glow: "#ff9a4d", hot: "#6d3516", bad: "#ff8f7d", brass: "#d8a343" };

class ServerError extends Error {
	constructor(status, message) { super(message); this.status = status; }
}

// ---- Drawing ----

const escape = text => String(text).replace(/[\u0000-\u001f]/g, " ").replace(/[&<>"']/g, c => "&#" + c.charCodeAt(0) + ";");

/** Splits a name over at most this many lines, cutting what doesn't fit. */
function wrap(text, width, lines) {
	const out = [""];
	for (let word of String(text).trim().split(/\s+/)) {
		while (word) {
			const line = out[out.length - 1], room = width - line.length - (line ? 1 : 0);
			if (word.length <= room) { out[out.length - 1] = line ? line + " " + word : word; break; }
			if (line) { out.push(""); continue; }
			out[out.length - 1] = word.slice(0, width);
			word = word.slice(width);
			if (word) out.push("");
		}
	}
	if (out.length > lines) {
		out.length = lines;
		out[lines - 1] = out[lines - 1].slice(0, width - 1) + "…";
	}
	return out;
}

const text = (value, y, size, color, weight = 600) =>
	`<text x="72" y="${y}" text-anchor="middle" font-family="Segoe UI, Helvetica, Arial, sans-serif" font-size="${size}" font-weight="${weight}" fill="${color}">${escape(value)}</text>`;
const lines = (value, y, color = C.text, count = 2) =>
	wrap(value, 12, count).map((line, i) => text(line, y + i * 24, 20, color)).join("");
const key = (body, ground = C.ground) =>
	`<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="144" height="144" viewBox="0 0 144 144"><rect width="144" height="144" fill="${ground}"/>${body}</svg>`;

function short(n) {
	if (n >= 1e9) return "∞";
	const cut = (by, unit) => (Math.floor(n / by * 10) / 10).toString() + unit;
	return n >= 1e6 ? cut(1e6, "M") : n >= 1e4 ? cut(1e3, "k") : String(n);
}

const draw = {
	message: (title, note) => key(lines(title, 58, C.text) + (note ? text(note, 122, 18, C.dim) : "")),
	switch(name, s) {
		const on = s.on, knob = on ? 90 : 54;
		return key(lines(name, 36) + `<rect x="36" y="76" width="72" height="36" rx="18" fill="${on ? C.hot : C.slot}"/>`
			+ `<circle cx="${knob}" cy="94" r="14" fill="${on ? C.glow : "#7b888b"}"/>`
			+ text(s.loaded ? on ? "On" : "Off" : "Not loaded", 134, 18, on ? C.glow : C.dim), on ? "#33261c" : C.ground);
	},
	sensor(name, s) {
		const strength = s.strength ?? 0, known = s.loaded && s.strength !== undefined;
		return key(lines(name, 36) + `<rect x="18" y="82" width="108" height="16" rx="8" fill="${C.slot}"/>`
			+ (strength ? `<rect x="18" y="82" width="${Math.max(16, 108 * strength / 15)}" height="16" rx="8" fill="${C.glow}"/>` : "")
			+ text(!s.loaded ? "Not loaded" : !known ? "Link is gone" : strength ? strength + " of 15" : "No power", 130, 20, strength ? C.glow : C.dim));
	},
	stock(name, item, picture, orders) {
		const low = item.count < (item.min || 0);
		return key((picture ? `<image x="40" y="8" width="64" height="64" xlink:href="data:image/png;base64,${picture}"/>` : lines(name, 36))
			+ text(item.endless ? "∞" : short(item.count), 106, 32, low ? C.bad : C.glow, 700)
			+ text(orders ? "Order " + short(orders) : picture ? wrap(name, 14, 1)[0] : "", 132, 17, C.dim), low ? "#46271f" : C.ground);
	},
	saved: (name, order, sent) => key(lines(name, 36) + `<rect x="18" y="72" width="108" height="38" rx="8" fill="${sent ? "#27402f" : C.brass}"/>`
		+ text(sent ? "Sent" : "Send", 98, 22, sent ? "#cdf0d5" : "#231a08", 700) + text(wrap(order.address, 15, 1)[0], 134, 17, C.dim)),
	train(name, t) {
		const where = t.derailed ? "Derailed" : t.to ? t.to : t.at ? t.at : t.speed > 0.1 ? "Moving" : "Stopped";
		const state = { none: "No schedule", done: "Finished", paused: "Paused", pausing: "Pausing", running: "" }[t.schedule]
			|| (t.to ? short(Math.round(t.distance)) + " blocks" : "Running");
		return key(lines(name, 36) + text(wrap(where, 13, 1)[0], 98, 19, t.derailed ? C.bad : C.dim)
			+ text(state, 130, 20, t.schedule === "paused" || t.schedule === "pausing" ? C.brass : C.glow));
	},
};

// ---- Off-Site ----

/** Home addresses get http, anything else https. Returns null if it can't be an address. */
function cleanAddress(raw) {
	let value = String(raw || "").trim();
	if (!value) return null;
	if (!/^https?:\/\//i.test(value)) value = (/^(localhost|[\d.]+|\[[\da-f:]+\])(:\d+)?(\/|$)/i.test(value) ? "http://" : "https://") + value;
	try { return new URL(value).origin; } catch { return null; }
}

async function request(address, token, path, body) {
	let response;
	try {
		response = await fetch(address + path, {
			method: body ? "POST" : "GET",
			headers: token ? { Authorization: "Bearer " + token } : {},
			body: body && JSON.stringify(body),
			signal: AbortSignal.timeout(TIMEOUT_MS),
		});
	} catch { throw new ServerError(0, "Can't reach the Minecraft server"); }
	const json = await response.json().catch(() => null);
	if (!response.ok) throw new ServerError(response.status, json?.error || "The server answered with error " + response.status);
	if (!json) throw new ServerError(0, "That address isn't an Off-Site page");
	return json;
}

// ---- Plugin ----

const KIND = id => id.slice(id.lastIndexOf(".") + 1);
const LISTS = { switch: "switches", sensor: "sensors", saved: "saved", train: "trains" };

class Plugin {
	constructor(send) {
		this.send = send;
		this.keys = new Map();
		this.stocks = new Map();
		this.pictures = new Map();
		this.account = {};
		this.state = null;
		this.problem = null;
		this.edits = 0;
		this.polling = false;
	}

	get linked() { return !!(this.account.address && this.account.token); }

	call(path, body) { return request(this.account.address, this.account.token, path, body); }

	async receive({ event, context, action, payload }) {
		switch (event) {
			case "didReceiveGlobalSettings": {
				const { address, token } = payload.settings || {};
				if (address === this.account.address && token === this.account.token) return;
				this.use({ address, token });
				return this.poll();
			}
			case "willAppear":
				this.keys.set(context, { action, kind: KIND(action), settings: payload.settings || {}, image: null, busy: false });
				this.paint();
				return this.poll();
			case "willDisappear":
				this.keys.delete(context);
				return;
			case "didReceiveSettings": {
				const shown = this.keys.get(context);
				if (!shown) return;
				shown.settings = payload.settings || {};
				this.paint();
				this.report(context);
				return this.poll();
			}
			case "keyDown": return this.press(context);
			case "propertyInspectorDidAppear": return this.report(context);
			case "sendToPlugin": return this.fromInspector(context, payload || {});
			case "systemDidWakeUp": return this.poll();
		}
	}

	use(account) {
		this.account = account;
		this.state = this.problem = null;
		this.stocks.clear();
		this.pictures.clear();
		this.edits++;
		this.paint();
	}

	save(account) {
		this.use(account);
		this.send({ event: "setGlobalSettings", context: this.uuid, payload: account });
	}

	async fromInspector(context, message) {
		if (message.type === "link") {
			const address = cleanAddress(message.address);
			try {
				if (!address) throw new Error("Enter your Off-Site address first");
				const { token } = await request(address, null, "/api/link", { code: String(message.code || "") });
				if (!token) throw new Error("That address isn't an Off-Site page");
				this.save({ address, token });
			} catch (e) { return this.report(context, e.message); }
			await this.poll();
		} else if (message.type === "unlink") {
			// Forget it here even if the server can't be reached.
			if (this.linked) await this.call("/api/unlink", {}).catch(() => {});
			this.save({ address: this.account.address });
		}
		return this.report(context);
	}

	/** Tells the settings panel what there is to choose from. */
	async report(context, error) {
		const shown = this.keys.get(context);
		if (!shown) return;
		const message = { address: this.account.address || "", linked: this.linked, player: this.state?.player, error: error || this.problem || "" };
		if (this.state) {
			const from = list => list.map(({ id, name, from }) => ({ id, name: name + (from ? " (" + from + ")" : "") }));
			if (shown.kind === "stock") {
				message.options = from(this.state.stocks);
				message.addresses = [...this.state.addresses, ...this.state.sharedAddresses];
				const id = shown.settings.stock;
				if (id && this.state.stocks.some(s => s.id === id)) {
					if (!this.stocks.has(id)) await this.loadStock(id).catch(() => {});
					message.items = (this.stocks.get(id)?.items || []).map(({ key, name }) => ({ key, name })).sort((a, b) => a.name.localeCompare(b.name));
				}
			} else message.options = from(this.state[LISTS[shown.kind]]);
		}
		this.send({ event: "sendToPropertyInspector", action: shown.action, context, payload: message });
	}

	async loadStock(id) {
		const account = this.account, stock = await this.call("/api/stock", { id });
		if (account === this.account) this.stocks.set(id, { items: stock.items, at: Date.now() });
	}

	async loadPictures() {
		const wanted = new Set();
		for (const shown of this.keys.values()) {
			const icon = this.itemOf(shown)?.icon;
			if (icon && !this.pictures.has(icon)) wanted.add(icon);
		}
		if (!wanted.size) return;
		const account = this.account, found = await this.call("/api/icons", { ids: [...wanted].slice(0, 60) });
		if (account === this.account) for (const id in found) this.pictures.set(id, found[id]);
	}

	itemOf(shown) {
		return shown.kind === "stock" ? this.stocks.get(shown.settings.stock)?.items.find(i => i.key === shown.settings.item) : undefined;
	}

	async poll() {
		if (this.polling || !this.linked || !this.keys.size) return;
		this.polling = true;
		const account = this.account, edits = this.edits;
		try {
			const state = await this.call("/api/state");
			if (account !== this.account) return;
			// A press since then makes this answer out of date.
			if (edits === this.edits) this.state = state;
			const lists = new Set([...this.keys.values()].filter(k => k.kind === "stock").map(k => k.settings.stock));
			for (const { id } of state.stocks)
				if (lists.has(id) && Date.now() - (this.stocks.get(id)?.at || 0) >= STOCK_MS) await this.loadStock(id);
			await this.loadPictures();
			this.problem = null;
		} catch (e) {
			if (account !== this.account) return;
			if (e.status === 401) this.save({ address: account.address });
			this.problem = e.status === 401 ? "This Stream Deck was unlinked. Get a new code to use it again." : e.message;
		} finally {
			this.polling = false;
			this.paint();
		}
	}

	picture(shown) {
		const { kind, settings } = shown;
		if (!this.linked) return draw.message("Not linked", "See settings");
		if (!this.state) return draw.message(this.problem ? "Offline" : "Off-Site", this.problem ? "" : "Loading");
		if (this.problem) {
			const name = settings.label || this.thing(shown)?.name || settings.itemName;
			return draw.message(name || "Offline", name ? "Offline" : "");
		}
		if (kind === "stock") {
			if (!settings.stock || !settings.item) return draw.message("Pick an item", "See settings");
			if (!this.state.stocks.some(s => s.id === settings.stock)) return draw.message(settings.label || "Stock list", "Gone");
			// An item that runs out drops off the list.
			const item = this.itemOf(shown), name = settings.label || item?.name || settings.itemName || "Item";
			if (!this.stocks.has(settings.stock)) return draw.message(name, "Loading");
			return draw.stock(name, item || { count: 0 }, item && this.pictures.get(item.icon), shown.sent ? 0 : orderOf(settings)?.count);
		}
		if (!settings.id) return draw.message("Pick one", "See settings");
		const thing = this.thing(shown);
		return thing ? draw[kind](settings.label || thing.name, thing, shown.sent) : draw.message(settings.label || "Gone", settings.label ? "Gone" : "");
	}

	thing(shown) {
		return this.state?.[LISTS[shown.kind]]?.find(t => t.id === shown.settings.id);
	}

	paint() {
		for (const [context, shown] of this.keys) {
			const image = this.picture(shown);
			if (image === shown.image) continue;
			shown.image = image;
			this.send({ event: "setImage", context, payload: { image: "data:image/svg+xml;charset=utf8," + encodeURIComponent(image), target: 0 } });
		}
	}

	async press(context) {
		const shown = this.keys.get(context);
		if (!shown || shown.busy || shown.kind === "sensor") return;
		const fail = () => this.send({ event: "showAlert", context });
		const thing = this.thing(shown), { settings } = shown;
		if (!this.linked || !this.state || shown.kind !== "stock" && !thing) return fail();
		const once = shown.kind === "saved" || shown.kind === "stock";
		shown.busy = true;
		try {
			if (shown.kind === "switch") {
				const on = settings.press === "on" || settings.press !== "off" && !thing.on, before = thing.on;
				this.edits++;
				thing.on = on;
				this.paint();
				try { await this.call("/api/switch", { id: thing.id, on }); }
				catch (e) { thing.on = before; throw e; }
				finally { this.edits++; }
			} else if (shown.kind === "train") {
				if (thing.schedule === "none" || thing.schedule === "done") return fail();
				await this.call("/api/train", { id: thing.id, paused: thing.schedule === "running" });
				this.edits++;
			} else if (shown.kind === "saved") {
				await this.call("/api/saved/send", { id: thing.id });
			} else {
				const order = orderOf(settings);
				// Without an order it only shows the count, so a press has nothing to do.
				if (!order) return;
				await this.call("/api/order", order.request);
				this.stocks.delete(settings.stock);
			}
			if (once) {
				shown.sent = true;
				this.send({ event: "showOk", context });
			}
		} catch (e) {
			this.log(shown.kind + ": " + e.message);
			fail();
		} finally {
			// Long enough that an eager double press doesn't order twice.
			const free = () => { shown.busy = shown.sent = false; this.paint(); };
			once ? setTimeout(free, LOCK_MS) : free();
			this.paint();
		}
		return this.poll();
	}

	log(message) { this.send({ event: "logMessage", payload: { message } }); }
}

function orderOf({ stock, item, amount, address }) {
	const count = Number(amount), to = String(address || "").trim();
	return stock && item && to && Number.isInteger(count) && count > 0
		? { count, request: { id: stock, address: to, items: [{ key: item, count }] } } : null;
}

function main(argv) {
	const option = name => argv[argv.indexOf("-" + name) + 1];
	const socket = new WebSocket("ws://127.0.0.1:" + option("port"));
	const plugin = new Plugin(message => socket.readyState === 1 && socket.send(JSON.stringify(message)));
	plugin.uuid = option("pluginUUID");
	socket.onopen = () => {
		socket.send(JSON.stringify({ event: option("registerEvent"), uuid: plugin.uuid }));
		plugin.send({ event: "getGlobalSettings", context: plugin.uuid });
		setInterval(() => plugin.poll(), STATE_MS);
	};
	socket.onmessage = ({ data }) => plugin.receive(JSON.parse(data)).catch(e => plugin.log(String(e.stack || e)));
	socket.onclose = () => process.exit();
}

if (require.main === module) main(process.argv);
module.exports = { cleanAddress, wrap, short, draw, Plugin };
