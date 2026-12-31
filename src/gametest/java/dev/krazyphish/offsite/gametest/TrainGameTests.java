package dev.krazyphish.offsite.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.Create;
import com.simibubi.create.content.contraptions.actors.trainControls.ControlsBlock;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.schedule.Schedule;
import com.simibubi.create.content.trains.schedule.ScheduleEntry;
import com.simibubi.create.content.trains.schedule.condition.ScheduledDelay;
import com.simibubi.create.content.trains.schedule.destination.DestinationInstruction;
import com.simibubi.create.content.trains.station.StationBlockEntity;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;

import dev.krazyphish.offsite.Offsite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A real train on real track, going back and forth between two stations. */
@GameTestHolder(Offsite.ID)
@PrefixGameTestTemplate(false)
public class TrainGameTests {
	/** High above the other tests, which are packed close together. */
	private static final int HEIGHT = 40;
	private static final int TRACK_LENGTH = 60;

	private final GameTestHelper t;
	private final ServerLevel level;
	private final BlockPos start;
	private final BlockPos stationA;
	private final BlockPos stationB;
	private final UUID owner = UUID.randomUUID();
	private Train train;

	private TrainGameTests(GameTestHelper t) {
		this.t = t;
		level = t.getLevel();
		start = t.absolutePos(new BlockPos(0, HEIGHT, 3));
		stationA = start.offset(10, 0, 2);
		stationB = start.offset(50, 0, 2);
	}

	@GameTest(template = "empty", timeoutTicks = 6000)
	public static void realTrainPausesAtItsNextStation(GameTestHelper t) {
		new TrainGameTests(t).run();
	}

	private void run() {
		forceChunks(true);
		for (int x = 0; x < TRACK_LENGTH; x++) {
			level.setBlockAndUpdate(start.offset(x, -1, 0), Blocks.STONE.defaultBlockState());
			level.setBlockAndUpdate(start.offset(x, 0, 0), AllBlocks.TRACK.getDefaultState().setValue(TrackBlock.SHAPE, TrackShape.XO));
		}
		// Trains can only enter a station from one side, so these face away from each other.
		station(stationA, true);
		station(stationB, false);
		t.startSequence().thenIdle(20)
			.thenExecute(() -> {
				blockEntity(stationA).getStation().name = "Mine " + owner;
				blockEntity(stationB).getStation().name = "Smelter " + owner;
				assemble();
			})
			.thenIdle(5)
			.thenExecute(() -> {
				train = Create.RAILWAYS.trains.values().stream().filter(x -> owner.equals(x.owner)).findFirst().orElse(null);
				t.assertTrue(train != null, "assembled: " + blockEntity(stationA).getBlockState());
				train.runtime.setSchedule(schedule(), false);
			})
			.thenWaitUntil(() -> t.assertTrue(isMoving(), "under way"))
			.thenExecute(() -> {
				t.assertTrue(Offsite.service().setTrainPaused(owner, train.id, true), "pause accepted");
				t.assertTrue(isMoving() && !train.runtime.paused, "doesn't stop between stations");
				t.assertTrue(shown().equals("pausing"), "phone shows " + shown());
				// Create does this itself when something disturbs the route, and then picks a new one.
				train.navigation.cancelNavigation();
			})
			.thenWaitUntil(() -> t.assertTrue(train.runtime.paused, "paused"))
			.thenExecute(() -> {
				t.assertTrue(train.getCurrentStation() == blockEntity(stationB).getStation(), "waits at the next station, not at " + train.getCurrentStation());
				t.assertTrue(train.speed == 0, "stands still");
				t.assertTrue(shown().equals("paused"), "phone shows " + shown());
			})
			// Its schedule would have sent it back after 5 seconds.
			.thenIdle(300)
			.thenExecute(() -> {
				t.assertTrue(train.speed == 0 && train.getCurrentStation() == blockEntity(stationB).getStation(), "still there");
				t.assertTrue(Offsite.service().setTrainPaused(owner, train.id, false), "resume accepted");
			})
			.thenWaitUntil(() -> t.assertTrue(isMoving(), "leaves again"))
			.thenWaitUntil(() -> t.assertTrue(train.getCurrentStation() == blockEntity(stationA).getStation(), "gets back to where it started"))
			.thenExecute(() -> {
				t.assertFalse(train.derailed, "no derailment");
				GameProfile friend = new GameProfile(UUID.randomUUID(), "Friend");
				t.assertFalse(Offsite.service().setTrainPaused(friend.getId(), train.id, true), "not a stranger's to pause");
				Offsite.service().linkPhone(Offsite.service().pairing.issue(friend), "phone");
				t.assertTrue(Offsite.service().share(new GameProfile(owner, "Driver"), friend.getId()), "shared");
				t.assertTrue(Offsite.service().state(friend).getAsJsonArray("trains").get(0).getAsJsonObject().get("from").getAsString().equals("Driver"), "friend sees whose it is");
				t.assertTrue(Offsite.service().setTrainPaused(friend.getId(), train.id, true) && train.runtime.paused, "friend pauses it, at once in a station");
				Create.RAILWAYS.removeTrain(train.id);
				forceChunks(false);
			})
			.thenSucceed();
	}

	private boolean isMoving() {
		return train.navigation.destination != null && train.speed != 0 && train.getCurrentStation() == null;
	}

	private String shown() {
		return Offsite.service().state(new GameProfile(owner, "Driver")).getAsJsonArray("trains").get(0).getAsJsonObject()
			.get("schedule").getAsString();
	}

	private StationBlockEntity blockEntity(BlockPos station) {
		return (StationBlockEntity) level.getBlockEntity(station);
	}

	private void station(BlockPos pos, boolean east) {
		level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
		level.setBlockAndUpdate(pos, AllBlocks.TRACK_STATION.getDefaultState());
		StationBlockEntity station = blockEntity(pos);
		CompoundTag tag = station.saveWithFullMetadata(level.registryAccess());
		tag.put("TargetTrack", NbtUtils.writeBlockPos(new BlockPos(0, 0, -2)));
		tag.putBoolean("TargetDirection", east);
		station.loadWithComponents(tag, level.registryAccess());
	}

	/** One bogey, with a driver and controls facing both ways. */
	private void assemble() {
		StationBlockEntity station = blockEntity(stationA);
		t.assertTrue(station.enterAssemblyMode(null), "assembly mode");
		Direction back = station.getAssemblyDirection();
		BlockPos track = station.edgePoint.getGlobalPosition();
		BlockPos bogey = track.relative(back).above();
		var state = level.getBlockState(track);
		level.setBlockAndUpdate(bogey, ((ITrackBlock) state.getBlock()).getBogeyAnchor(level, track, state));
		BlockPos floor = bogey.above();
		for (int i = -1; i <= 1; i++)
			level.setBlockAndUpdate(floor.relative(back, i), AllBlocks.RAILWAY_CASING.getDefaultState());
		level.setBlockAndUpdate(floor.above(), AllBlocks.BLAZE_BURNER.getDefaultState()
			.setValue(BlazeBurnerBlock.HEAT_LEVEL, BlazeBurnerBlock.HeatLevel.SMOULDERING));
		for (Direction side : List.of(back, back.getOpposite()))
			level.setBlockAndUpdate(floor.above().relative(side), AllBlocks.TRAIN_CONTROLS.getDefaultState()
				.setValue(ControlsBlock.FACING, side.getOpposite()));
		level.addFreshEntity(new SuperGlueEntity(level, AABB.encapsulatingFullBlocks(bogey.relative(back, -1), floor.above().relative(back, 1))));
		station.assemble(owner);
		station.exitAssemblyMode();
	}

	private Schedule schedule() {
		Schedule schedule = new Schedule();
		schedule.cyclic = true;
		for (String name : List.of("Smelter " + owner, "Mine " + owner)) {
			DestinationInstruction destination = new DestinationInstruction();
			CompoundTag text = new CompoundTag();
			text.putString("Text", name);
			destination.setData(level.registryAccess(), text);
			ScheduleEntry entry = new ScheduleEntry();
			entry.instruction = destination;
			entry.conditions.add(new ArrayList<>(List.of(new ScheduledDelay())));
			schedule.entries.add(entry);
		}
		return schedule;
	}

	private void forceChunks(boolean force) {
		ChunkPos from = new ChunkPos(start.offset(-16, 0, -16));
		ChunkPos to = new ChunkPos(start.offset(TRACK_LENGTH + 16, 0, 16));
		ChunkPos.rangeClosed(from, to).forEach(c -> level.setChunkForced(c.x, c.z, force));
	}
}
