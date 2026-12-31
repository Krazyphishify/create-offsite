package dev.krazyphish.offsite.client;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.simibubi.create.AllBlocks;

import dev.krazyphish.offsite.OffsiteNetwork.Action;
import dev.krazyphish.offsite.OffsiteNetwork.Entry;
import dev.krazyphish.offsite.OffsiteNetwork.Kind;
import dev.krazyphish.offsite.OffsiteNetwork.Settings;
import dev.krazyphish.offsite.OffsiteService;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/** Drawn as a brass phone. Names are saved on Enter, on leaving the field, and on closing. */
public class SettingsScreen extends Screen {
	private static final int WIDTH = 196;
	private static final int HEIGHT = 226;
	private static final int ROWS = 5;
	private static final int ROW_HEIGHT = 22;

	private static final int OUTLINE = 0xFF3B2512;
	private static final int BRASS = 0xFFC8924A;
	private static final int BRASS_LIGHT = 0xFFEBC67C;
	private static final int BRASS_DARK = 0xFF8F5F2C;
	private static final int GLASS = 0xFF20272A;
	private static final int GLASS_EDGE = 0xFF11171A;
	private static final int TEXT = 0xFFE9ECE6;
	private static final int DIM = 0xFFA0ADAD;
	private static final int GLOW = 0xFFFF9A4D;
	private static final int BAD = 0xFFFF8F7D;

	private Settings settings;
	private int page;
	private int left;
	private int top;
	/** Things clicked once to delete; a second click means it. */
	private final Set<UUID> armed = new HashSet<>();
	private boolean unlinkArmed;
	private EditBox editing;
	private Entry editingEntry;

	private SettingsScreen(Settings settings) {
		super(Component.translatable("item.offsite.offsite_link"));
		this.settings = settings;
	}

	public static void show(Settings settings) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.screen instanceof SettingsScreen open) {
			open.settings = settings;
			open.armed.clear();
			open.unlinkArmed = false;
			open.editing = null;
			open.rebuildWidgets();
		} else
			minecraft.setScreen(new SettingsScreen(settings));
	}

	private void send(Kind kind, UUID id, String name) {
		PacketDistributor.sendToServer(new Action(kind, id, name));
	}

	@Override
	protected void init() {
		left = (width - WIDTH) / 2;
		top = (height - HEIGHT) / 2;
		if (!settings.code().isEmpty()) {
			addRenderableWidget(Button.builder(Component.translatable("offsite.screen.settings"), b -> {
				settings = new Settings("", "", settings.reach(), settings.phones(), settings.entries());
				rebuildWidgets();
			}).bounds(left + 18, top + HEIGHT - 40, WIDTH - 36, 20).build());
			return;
		}

		List<Entry> entries = settings.entries();
		int pages = Math.max(1, (entries.size() + ROWS - 1) / ROWS);
		page = Math.min(page, pages - 1);
		for (int i = 0; i < ROWS && page * ROWS + i < entries.size(); i++)
			addRow(entries.get(page * ROWS + i), top + 40 + i * ROW_HEIGHT);

		if (pages > 1) {
			addRenderableWidget(Button.builder(Component.literal("<"), b -> turn(-1))
				.bounds(left + WIDTH - 62, top + 18, 20, 16).build()).active = page > 0;
			addRenderableWidget(Button.builder(Component.literal(">"), b -> turn(1))
				.bounds(left + WIDTH - 38, top + 18, 20, 16).build()).active = page < pages - 1;
		}

		Button link = addRenderableWidget(Button.builder(Component.translatable("offsite.screen.link"),
			b -> send(Kind.NEW_CODE, Util.NIL_UUID, "")).bounds(left + 18, top + HEIGHT - 40, 78, 20).build());
		link.active = settings.reach().port() != 0;
		Button unlink = addRenderableWidget(Button.builder(Component.translatable("offsite.screen.unlink"), b -> {
			if (unlinkArmed)
				send(Kind.UNLINK_PHONES, Util.NIL_UUID, "");
			unlinkArmed = true;
			b.setMessage(Component.translatable("offsite.screen.sure"));
		}).bounds(left + 100, top + HEIGHT - 40, 78, 20).build());
		unlink.active = settings.phones() > 0;
	}

	private void addRow(Entry entry, int y) {
		EditBox box = new EditBox(font, left + 38, y, WIDTH - 38 - 42, 18, Component.translatable("offsite.screen.name")) {
			@Override
			public void setFocused(boolean focused) {
				boolean leaving = isFocused() && !focused;
				super.setFocused(focused);
				if (focused) {
					editing = this;
					editingEntry = entry;
				} else if (leaving)
					saveName();
			}
		};
		box.setMaxLength(OffsiteService.MAX_NAME_LENGTH);
		box.setValue(entry.name());
		box.moveCursorToStart(false);
		addRenderableWidget(box);
		addRenderableWidget(Button.builder(Component.literal("✕"), b -> {
			if (!armed.add(entry.id()))
				send(Kind.REMOVE, entry.id(), "");
			b.setMessage(Component.literal("?").withColor(BAD));
			b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("offsite.screen.remove_sure")));
		}).bounds(left + WIDTH - 38, y - 1, 20, 20)
			.tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("offsite.screen.remove"))).build());
	}

	private void turn(int by) {
		page += by;
		rebuildWidgets();
	}

	private void saveName() {
		if (editing == null)
			return;
		String name = editing.getValue().strip();
		Entry entry = editingEntry;
		editing = null;
		if (!name.equals(entry.name()))
			send(Kind.RENAME, entry.id(), name);
	}

	@Override
	public boolean keyPressed(int key, int scan, int modifiers) {
		if (editing != null && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
			setFocused(null);
			return true;
		}
		return super.keyPressed(key, scan, modifiers);
	}

	@Override
	public boolean mouseClicked(double x, double y, int button) {
		if (super.mouseClicked(x, y, button))
			return true;
		setFocused(null);
		return false;
	}

	@Override
	public void removed() {
		saveName();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partial) {
		renderTransparentBackground(g);
		int right = left + WIDTH;
		int bottom = top + HEIGHT;
		// Antenna, then body, then glass
		g.fill(right - 32, top - 16, right - 22, top, OUTLINE);
		g.fill(right - 30, top - 14, right - 24, top, BRASS);
		g.fill(right - 30, top - 14, right - 28, top, BRASS_LIGHT);
		g.fill(right - 30, top - 14, right - 24, top - 10, GLOW);
		g.fill(left + 2, top, right - 2, bottom, OUTLINE);
		g.fill(left, top + 2, right, bottom - 2, OUTLINE);
		g.fill(left + 2, top + 2, right - 2, bottom - 2, BRASS);
		g.fill(left + 2, top + 2, right - 2, top + 4, BRASS_LIGHT);
		g.fill(left + 2, top + 2, left + 4, bottom - 2, BRASS_LIGHT);
		g.fill(left + 4, bottom - 4, right - 2, bottom - 2, BRASS_DARK);
		g.fill(right - 4, top + 4, right - 2, bottom - 2, BRASS_DARK);
		g.fill(left + 9, top + 9, right - 9, bottom - 13, GLASS_EDGE);
		g.fill(left + 11, top + 11, right - 11, bottom - 15, GLASS);
		g.fill(left + WIDTH / 2 - 12, bottom - 10, left + WIDTH / 2 + 12, bottom - 7, BRASS_DARK);
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
		super.render(g, mouseX, mouseY, partial);
		g.drawString(font, title, left + 18, top + 20, GLOW, false);
		if (settings.code().isEmpty())
			renderSettings(g);
		else
			renderCode(g);
	}

	private void renderCode(GuiGraphics g) {
		int y = wrapped(g, Component.translatable("offsite.screen.open", pageAddress()), top + 40, TEXT);
		y = wrapped(g, Component.translatable("offsite.screen.type_code"), y + 6, TEXT) + 10;
		String code = settings.code().substring(0, 4) + "-" + settings.code().substring(4);
		g.pose().pushPose();
		g.pose().translate(left + WIDTH / 2f, y, 0);
		g.pose().scale(2.5f, 2.5f, 1);
		g.drawString(font, code, -font.width(code) / 2, 0, GLOW, false);
		g.pose().popPose();
		wrapped(g, Component.translatable("offsite.screen.code_limits"), y + 34, DIM);
	}

	private void renderSettings(GuiGraphics g) {
		for (int i = 0; i < ROWS && page * ROWS + i < settings.entries().size(); i++)
			g.renderItem((settings.entries().get(page * ROWS + i).stock() ? AllBlocks.STOCK_LINK : AllBlocks.REDSTONE_LINK).asStack(),
				left + 17, top + 41 + i * ROW_HEIGHT);
		if (settings.entries().isEmpty())
			wrapped(g, Component.translatable("offsite.screen.empty"), top + 42, DIM);

		if (settings.reach().port() == 0)
			wrapped(g, Component.translatable("offsite.screen.down"), top + HEIGHT - 72, BAD);
		else if (!settings.notice().isEmpty())
			wrapped(g, Component.translatable(settings.notice()), top + HEIGHT - 62, BAD);
		else
			g.drawString(font, Component.translatable(settings.phones() == 1 ? "offsite.screen.phone" : "offsite.screen.phones",
				settings.phones()), left + 18, top + HEIGHT - 54, DIM, false);
	}

	/** Returns the y below the text. */
	private int wrapped(GuiGraphics g, Component text, int y, int color) {
		for (FormattedCharSequence line : font.split(text, WIDTH - 36)) {
			g.drawString(font, line, left + 18, y, color, false);
			y += 10;
		}
		return y;
	}

	/** Without a configured address, we only know it if you joined by a home network IP. Anything else may not lead to the page. */
	private Component pageAddress() {
		if (!settings.reach().address().isEmpty())
			return Component.literal(settings.reach().address()).withColor(GLOW);
		var server = Minecraft.getInstance().getCurrentServer();
		if (server != null) {
			String host = server.ip.split(":")[0];
			if (host.matches("(192\\.168|10\\.\\d+|172\\.(1[6-9]|2\\d|3[01]))\\.\\d+\\.\\d+"))
				return Component.literal("http://" + host + ":" + settings.reach().port()).withColor(GLOW);
		}
		return Component.translatable("offsite.screen.generic_address", String.valueOf(settings.reach().port())).withColor(GLOW);
	}
}
