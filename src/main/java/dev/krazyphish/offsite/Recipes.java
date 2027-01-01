package dev.krazyphish.offsite;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.jetbrains.annotations.Nullable;

import com.simibubi.create.content.kinetics.deployer.ItemApplicationRecipe;
import com.simibubi.create.content.logistics.BigItemStack;
import com.simibubi.create.content.logistics.stockTicker.PackageOrder;
import com.simibubi.create.content.logistics.stockTicker.PackageOrderWithCrafts.CraftingEntry;
import com.simibubi.create.content.processing.recipe.HeatCondition;
import com.simibubi.create.content.processing.recipe.ProcessingRecipe;

import dev.krazyphish.offsite.OffsiteData.OrderItem;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.SingleItemRecipe;

/**
 * Works out what a recipe takes from a stock list. JEI only exists in the players' own games, but the server has the
 * same recipes, so the phone can use them while nobody is playing.
 */
public class Recipes {
	private static final int GRID = 3;

	/** Something a recipe takes: this many of any of these items each time. */
	public record Need(Ingredient ingredient, int per) {}

	/** @param slots which need goes where on a crafting grid, -1 for nothing. Null if it isn't made on one. */
	public record Entry(ResourceLocation id, ItemStack result, String key, String name, String kind, List<Need> needs,
		@Nullable int[] slots, List<String> extras) {}

	/** What to order. The crafts tell Mechanical Crafters where each item goes. */
	public record Plan(List<OrderItem> items, List<CraftingEntry> crafts) {}

	private final Map<String, List<Entry>> byResult = new LinkedHashMap<>();
	private final Map<ResourceLocation, Entry> byId = new LinkedHashMap<>();

	public Recipes(Collection<RecipeHolder<?>> recipes, HolderLookup.Provider registries) {
		for (RecipeHolder<?> holder : recipes) {
			Entry entry;
			try {
				entry = read(holder, registries);
			} catch (RuntimeException e) {
				// One mod's odd recipe shouldn't hide everybody else's.
				Offsite.LOGGER.debug("Can't read recipe {}", holder.id(), e);
				continue;
			}
			if (entry == null)
				continue;
			byId.put(entry.id(), entry);
			byResult.computeIfAbsent(entry.key(), k -> new ArrayList<>()).add(entry);
		}
	}

	public Optional<Entry> get(ResourceLocation id) {
		return Optional.ofNullable(byId.get(id));
	}

	/** Every way to make this. */
	public List<Entry> making(String key) {
		return byResult.getOrDefault(key, List.of());
	}

	/** Things you can make with this in their name, the closest names first. */
	public List<List<Entry>> search(String query, int limit) {
		String text = query.toLowerCase(Locale.ROOT);
		return byResult.values().stream().filter(ways -> lowerName(ways).contains(text))
			.sorted(Comparator.comparing((List<Entry> ways) -> !lowerName(ways).startsWith(text))
				.thenComparing(ways -> lowerName(ways).length()).thenComparing(Recipes::lowerName))
			.limit(limit).toList();
	}

	private static String lowerName(List<Entry> ways) {
		return ways.get(0).name().toLowerCase(Locale.ROOT);
	}

	/** Null for recipes that don't say plainly how many of each item they take. */
	private static @Nullable Entry read(RecipeHolder<?> holder, HolderLookup.Provider registries) {
		Recipe<?> recipe = holder.value();
		List<String> extras = new ArrayList<>();
		if (recipe instanceof ProcessingRecipe<?, ?> processing) {
			// A chance to get something isn't a way to make it.
			if (processing.getRollableResults().isEmpty() || processing.getRollableResults().get(0).getChance() < 1
				|| recipe instanceof ItemApplicationRecipe applied && applied.shouldKeepHeldItem())
				return null;
			processing.getFluidIngredients().stream().filter(f -> f.getFluids().length > 0)
				.forEach(f -> extras.add(f.amount() + " mB of " + f.getFluids()[0].getHoverName().getString()));
			if (processing.getRequiredHeat() != HeatCondition.NONE)
				extras.add(processing.getRequiredHeat() == HeatCondition.SUPERHEATED ? "a superheated Blaze Burner" : "a heated Blaze Burner");
		} else if (!(recipe instanceof CraftingRecipe && !recipe.isSpecial()
			|| recipe instanceof AbstractCookingRecipe || recipe instanceof SingleItemRecipe))
			return null;

		ItemStack result = recipe.getResultItem(registries);
		if (result.isEmpty())
			return null;
		List<Need> needs = new ArrayList<>();
		List<Ingredient> ingredients = recipe.getIngredients();
		int[] uses = new int[ingredients.size()];
		for (int i = 0; i < uses.length; i++) {
			Ingredient ingredient = ingredients.get(i);
			uses[i] = -1;
			if (ingredient.isEmpty())
				continue;
			if (ingredient.hasNoItems())
				return null;
			for (int n = 0; n < needs.size() && uses[i] < 0; n++)
				if (needs.get(n).ingredient().equals(ingredient))
					uses[i] = n;
			if (uses[i] < 0) {
				uses[i] = needs.size();
				needs.add(new Need(ingredient, 0));
			}
			needs.set(uses[i], new Need(ingredient, needs.get(uses[i]).per() + 1));
		}
		if (needs.isEmpty())
			return null;
		ItemStack one = result.copyWithCount(1);
		return new Entry(holder.id(), result.copy(), OffsiteService.itemKey(one), one.getHoverName().getString(), kind(recipe),
			List.copyOf(needs), recipe instanceof CraftingRecipe ? slots(recipe, uses) : null, List.copyOf(extras));
	}

	private static String kind(Recipe<?> recipe) {
		String path = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType()).getPath().replace('_', ' ');
		return path.substring(0, 1).toUpperCase(Locale.ROOT) + path.substring(1);
	}

	/** Null if it doesn't fit on a 3x3 grid. Narrow recipes go in the middle, like Create's own orders. */
	private static @Nullable int[] slots(Recipe<?> recipe, int[] uses) {
		int width = GRID;
		int height = (uses.length + GRID - 1) / GRID;
		if (recipe instanceof ShapedRecipe shaped) {
			width = shaped.getWidth();
			height = shaped.getHeight();
		}
		if (width > GRID || height > GRID)
			return null;
		int[] slots = new int[GRID * GRID];
		Arrays.fill(slots, -1);
		for (int i = 0; i < uses.length; i++)
			slots[(i / width + (height == 1 ? 1 : 0)) * GRID + i % width + (width == 1 ? 1 : 0)] = uses[i];
		return slots;
	}

	/** What each need could be filled with, the most plentiful first. */
	public static List<List<BigItemStack>> options(Entry entry, List<BigItemStack> stock) {
		return entry.needs().stream().map(need -> stock.stream().filter(s -> s.count > 0 && need.ingredient().test(s.stack))
			.sorted(Comparator.comparingInt((BigItemStack s) -> s.count).reversed()).toList()).toList();
	}

	/** Picks the items to make this so many times, or null if there aren't enough. */
	public static @Nullable Plan plan(Entry entry, List<List<BigItemStack>> options, int times) {
		Map<BigItemStack, Integer> taken = new LinkedHashMap<>();
		List<List<OrderItem>> picks = new ArrayList<>(Stream.generate(() -> (List<OrderItem>) null).limit(options.size()).toList());
		// Whatever has the least choice goes first, so nothing pickier finds its only option used up.
		List<Integer> order = new ArrayList<>();
		for (int i = 0; i < options.size(); i++)
			order.add(i);
		order.sort(Comparator.comparingInt(i -> options.get(i).size()));
		for (int i : order) {
			long left = (long) entry.needs().get(i).per() * times;
			List<OrderItem> pick = new ArrayList<>();
			for (BigItemStack option : options.get(i)) {
				int used = taken.getOrDefault(option, 0);
				int take = (int) Math.min(left, option.count - used);
				if (take <= 0)
					continue;
				taken.put(option, used + take);
				pick.add(new OrderItem(option.stack.copyWithCount(1), take));
				left -= take;
				if (left == 0)
					break;
			}
			if (left > 0)
				return null;
			picks.set(i, pick);
		}
		List<OrderItem> items = taken.entrySet().stream().map(e -> new OrderItem(e.getKey().stack.copyWithCount(1), e.getValue())).toList();
		return new Plan(items, entry.slots() == null ? List.of() : crafts(entry, picks, times));
	}

	/** One entry per arrangement: 10 crafts with oak planks, then 2 with birch. */
	private static List<CraftingEntry> crafts(Entry entry, List<List<OrderItem>> picks, int times) {
		// The items for each need, one after another, and how far along we are.
		int[] done = new int[picks.size()];
		List<CraftingEntry> crafts = new ArrayList<>();
		for (int made = 0; made < times;) {
			int repeat = times - made;
			int[] next = done.clone();
			List<BigItemStack> pattern = new ArrayList<>();
			for (int slot : entry.slots()) {
				if (slot < 0) {
					pattern.add(new BigItemStack(ItemStack.EMPTY, 1));
					continue;
				}
				pattern.add(new BigItemStack(at(picks.get(slot), next[slot]).copy(), 1));
				next[slot]++;
			}
			// The same arrangement works for as long as no need runs out of what it is using now.
			for (int n = 0; n < picks.size(); n++) {
				int per = entry.needs().get(n).per();
				boolean mixed = at(picks.get(n), done[n]) != at(picks.get(n), done[n] + per - 1);
				repeat = Math.min(repeat, mixed ? 1 : leftOf(picks.get(n), done[n]) / per);
			}
			for (int n = 0; n < picks.size(); n++)
				done[n] += entry.needs().get(n).per() * repeat;
			crafts.add(new CraftingEntry(new PackageOrder(pattern), repeat));
			made += repeat;
		}
		return crafts;
	}

	private static ItemStack at(List<OrderItem> pick, int index) {
		for (OrderItem item : pick) {
			if (index < item.count())
				return item.item();
			index -= item.count();
		}
		throw new IllegalArgumentException("Picked too few");
	}

	/** How many more of the item at this index follow, itself included. */
	private static int leftOf(List<OrderItem> pick, int index) {
		for (OrderItem item : pick) {
			if (index < item.count())
				return item.count() - index;
			index -= item.count();
		}
		throw new IllegalArgumentException("Picked too few");
	}
}
