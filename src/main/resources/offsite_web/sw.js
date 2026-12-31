"use strict";
// Only here for notifications. The page itself always comes fresh from the server.
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", event => event.waitUntil(self.clients.claim()));

self.addEventListener("push", event => {
	const message = event.data ? event.data.json() : { title: "Create: Off-Site", body: "" };
	event.waitUntil(self.registration.showNotification(message.title, { body: message.body, icon: "/icon.png" }));
});

self.addEventListener("notificationclick", event => {
	event.notification.close();
	event.waitUntil((async () => {
		const pages = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
		if (!pages.length) return self.clients.openWindow("/#stock");
		pages[0].postMessage("stock");
		return pages[0].focus();
	})());
});
