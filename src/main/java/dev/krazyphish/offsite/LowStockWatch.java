package dev.krazyphish.offsite;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import com.simibubi.create.Create;
import com.simibubi.create.content.logistics.packagerLink.LogisticsManager;
import com.simibubi.create.content.logistics.packagerLink.LogisticsNetwork;

import dev.krazyphish.offsite.OffsiteData.Alert;
import dev.krazyphish.offsite.OffsiteData.StockView;

/** Decides when running low is worth a notification: once, until it has been topped up again. */
public class LowStockWatch {
	public record Low(String item, int count, String list) {}

	/** For things that hover around their minimum. */
	public static final long COOLDOWN_MS = 30 * 60_000;

	private final OffsiteData data;
	private final LongSupplier clock;
	private final Predicate<UUID> wanted;
	private final BiConsumer<UUID, List<Low>> notify;
	private final Map<String, Long> lastTold = new HashMap<>();
	/** Low the last time we looked. */
	private final Set<String> suspects = new HashSet<>();

	/** Wanted says which players have anywhere to send notifications to. */
	public LowStockWatch(OffsiteData data, LongSupplier clock, Predicate<UUID> wanted, BiConsumer<UUID, List<Low>> notify) {
		this.data = data;
		this.clock = clock;
		this.wanted = wanted;
		this.notify = notify;
	}

	public void check() {
		for (UUID owner : data.stocks.stream().map(StockView::owner).distinct().filter(wanted).toList()) {
			List<Low> news = new ArrayList<>();
			for (StockView stock : data.stocks)
				if (stock.owner().equals(owner))
					check(stock, news);
			if (!news.isEmpty())
				notify.accept(owner, news);
		}
	}

	private void check(StockView stock, List<Low> news) {
		if (data.alerts.stream().noneMatch(a -> a.stock().equals(stock.id())))
			return;
		LogisticsNetwork network = Create.LOGISTICS.logisticsNetworks.get(stock.network());
		// While part of the storage isn't loaded, the count says nothing. Wait until we can see all of it.
		if (network == null || OffsiteService.lockedFor(stock.owner(), network) || network.totalLinks.isEmpty()
			|| Create.LOGISTICS.getUnloadedLinkCount(stock.network()) > 0)
			return;
		var summary = LogisticsManager.getSummaryOfNetwork(stock.network(), true);
		data.alerts.replaceAll(alert -> {
			if (!alert.stock().equals(stock.id()))
				return alert;
			String key = stock.id() + OffsiteService.itemKey(alert.item());
			int count = summary.getCountOf(alert.item());
			if (count >= alert.min()) {
				suspects.remove(key);
				return withTold(alert, false);
			}
			// Create's count is off for a moment after an order, so one low reading isn't enough.
			if (alert.told() || suspects.add(key) || clock.getAsLong() - lastTold.getOrDefault(key, -COOLDOWN_MS) < COOLDOWN_MS)
				return alert;
			lastTold.put(key, clock.getAsLong());
			news.add(new Low(alert.item().getHoverName().getString(), count, stock.name()));
			return withTold(alert, true);
		});
	}

	private Alert withTold(Alert alert, boolean told) {
		if (alert.told() == told)
			return alert;
		data.setDirty();
		return new Alert(alert.stock(), alert.item(), alert.min(), told);
	}
}
