package gttests.vfn;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizons.horizonqa.api.GameTestHelper;
import com.gtnewhorizons.horizonqa.api.annotation.GameTest;
import com.gtnewhorizons.horizonqa.api.annotation.GameTestHolder;

import gregtech.api.enums.Mods;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.integratedfluid.IntegratedFluidNetwork;

@GameTestHolder(value = Mods.ModIDs.GREG_TECH, templatePrefix = "vfn")
public class FeedwaterPlantTests {
    private static final int RUN_UP = 12_000, WINDOW = 1_000, WINDOWS = 3, PACKET = 2048;

    @GameTest(template = "condensing_plant", timeoutTicks = 15500)
    public static void continuousWithPreheat(GameTestHelper h) {
        run(h, true);
    }

    @GameTest(template = "condensing_plant", timeoutTicks = 15500)
    public static void continuousWithoutPreheat(GameTestHelper h) {
        run(h, false);
    }

    private static void run(GameTestHelper h, boolean connected) {
        var fixture = VaporOutletTests.placeFeedwaterPlant(h);
        var plant = fixture.plant();
        var loop = plant.loop();
        var rig = loop.plant().rig();
        class Trial {
            final List<Supplier<IntegratedFluidNetwork>> chambers = Arrays.asList(fixture.outlet()::getNetwork,
                rig.steam().hot()::getNetwork, fixture.exhaustTap()::getNetwork, fixture.pocket()::getNetwork,
                plant.coolant()::getNetwork);
            final AmbientTests.AmbientMeter[] ambient = new AmbientTests.AmbientMeter[5];
            long boilerIn, collectorIn, feedIn, load, recovered;
            int ticks, missed;
            Sample previous, first;

            void start() {
                for (int i = 0; i < chambers.size(); i++) {
                    var port = chambers.get(i);
                    h.assertEquals(0L, port.get().getAmountQ(), "Cold start with empty chambers");
                    ambient[i] = new AmbientTests.AmbientMeter(h, port);
                }
                if (connected) h.assertTrue(fixture.pocket().connect(ForgeDirection.NORTH) > 0, "Passive contact connected");
                plant.fill(h);
                loop.pump().enableWorking();
                fixture.feedPump().enableWorking();
                h.onEachTick("serve the EV load and meter both pumps", this::tick);
            }

            void tick() {
                if (ticks >= RUN_UP + WINDOW * WINDOWS) return;
                ++ticks;
                // After commissioning, supply heat only when the load holds fewer than four packets
                if (ticks <= RUN_UP || raw(rig.load()) < 4L * PACKET) boilerIn += plant.powerBoiler();
                collectorIn += VaporOutletTests.acceptMv(loop.power(), ForgeDirection.NORTH);
                feedIn += VaporOutletTests.acceptMv(fixture.power(), ForgeDirection.NORTH);
                long draw = ticks <= RUN_UP ? rig.load().getStoredEU() : (ticks % 20 == 0 ? PACKET : 0);
                if (draw > 0) {
                    if (rig.load().decreaseStoredEnergyUnits(draw, false)) load += draw;
                    else if (ticks > RUN_UP) missed++;
                }
                var hx = fixture.recuperator();
                if (hx.getTimer() % 20 == 0) {
                    var tag = new NBTTagCompound();
                    var tile = (TileEntity)hx;
                    hx.getMetaTileEntity().getWailaNBTData(FakePlayerFactory.getMinecraft((WorldServer)h.getWorld()),
                        tile, tag, h.getWorld(), tile.xCoord, tile.yCoord, tile.zCoord);
                    // The front faces the exhaust. Count signed heat into the feed side instead
                    recovered -= Math.round(tag.getDouble("heatToFrontEuPerTick") * 20_000_000);
                }
                if (ticks >= RUN_UP && (ticks - RUN_UP) % WINDOW == 0) sample();
            }

            void sample() {
                long[] energy = new long[chambers.size()], mass = new long[chambers.size()];
                h.assertEquals(5L, chambers.stream().map(Supplier::get).distinct().count(), "Five independent live chambers");
                long environment = 0;
                for (int i = 0; i < chambers.size(); i++) {
                    var chamber = chambers.get(i).get();
                    mass[i] = chamber.getAmountQ();
                    energy[i] = chamber.getCanonicalState().totalEnergy().rawUnits();
                    environment += ambient[i].heatMicroEu();
                }
                long boiler = boilerIn - plant.heaters().stream().mapToLong(FeedwaterPlantTests::raw).sum();
                long receiver = raw(rig.load()), dynamo = raw(rig.dynamo());
                long shaft = rig.shaftWork(load + receiver) + dynamo - rig.dynamo().getStoredEU();
                var s = new Sample(boiler, collectorIn - raw(loop.power()), feedIn - raw(fixture.power()), load,
                    shaft, Arrays.stream(energy).sum(), environment, recovered);
                h.recordDiagnostic("Preheat " + connected + " tick=" + ticks + " drum/inlet/exhaust/feed/coolant microkg="
                    + Arrays.toString(mass) + " microEU=" + Arrays.toString(energy) + " dynamo/load EU=" + dynamo + "/" + receiver);
                h.assertEquals(16_000_000L, mass[0] + mass[1] + mass[2] + mass[3], "All working water retained");
                h.assertEquals(1_200_000_000L, mass[4], "Separate coolant retained");
                if (previous != null) {
                    var a = previous;
                    long heat = s.boiler - a.boiler, collect = s.collect - a.collect, feed = s.feed - a.feed;
                    long work = s.shaft - a.shaft, deltaU = s.internal - a.internal, qAmbient = s.environment - a.environment;
                    h.recordDiagnostic("Preheat " + connected + " window=" + (ticks - RUN_UP) / WINDOW + " boiler=" + heat
                        + " collector=" + collect + " feedPump=" + feed + " load=" + (s.load - a.load) + " shaft=" + work
                        + " deltaMicroEU=" + deltaU + " ambientMicroEU=" + qAmbient + " recoveredMicroEU=" + (s.recovered - a.recovered)
                        + " missedPacketsTotal=" + missed);
                    h.assertEquals((heat + collect + feed - work) * 1_000_000L + qAmbient, deltaU, "Five-chamber energy ledger");
                } else first = s;
                previous = s;
            }
        }
        var trial = new Trial();
        h.startSequence().thenWaitUntil(() -> plant.ready(h)).thenExecute(() -> fixture.isolateReturn(h))
            .thenWaitUntil(() -> fixture.checkRoutes(h)).thenExecute(trial::start)
            .thenWaitUntil(() -> h.assertTrue(trial.ticks == RUN_UP + WINDOWS * WINDOW, "Complete fixed service interval"))
            .thenExecute(() -> {
                var a = trial.first;
                var b = trial.previous;
                h.assertTrue(b.collect > a.collect && b.feed > a.feed, "Both pumps delivered during service");
                if (connected) h.assertTrue(b.recovered > a.recovered, "Net heat recovered during continuous flow");
                else h.assertEquals(0L, b.recovered, "No heat through disconnected exchanger");
                h.assertEquals(0, trial.missed, "Every scheduled EV packet supplied");
                h.assertEquals((long) PACKET * WINDOWS * WINDOW / 20, b.load - a.load, "Matched load and duration");
            }).thenSucceed();
    }

    private record Sample(long boiler, long collect, long feed, long load, long shaft, long internal, long environment, long recovered) {}

    private static long raw(IGregTechTileEntity tile) {
        return ((MetaTileEntity)tile.getMetaTileEntity()).getEUVar();
    }
}
