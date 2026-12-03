package gttests.vfn;

import static net.minecraftforge.common.util.ForgeDirection.*;

import java.util.Arrays;

import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidRegistry;

import com.gtnewhorizons.horizonqa.api.GameTestHelper;
import com.gtnewhorizons.horizonqa.api.annotation.GameTest;
import com.gtnewhorizons.horizonqa.api.annotation.GameTestHolder;

import gregtech.api.enums.MetaTileEntityIDs;
import gregtech.api.enums.Mods;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.integratedfluid.IFNAmbientTemperature;
import gregtech.api.metatileentity.implementations.integratedfluid.MTEIntegratedFluidInputHatch;
import gregtech.api.metatileentity.implementations.integratedfluid.MTEIntegratedFluidOutputHatch;
import gregtech.api.metatileentity.implementations.integratedfluid.MTEIntegratedFluidPipe;
import gregtech.api.metatileentity.implementations.integratedfluid.MTEIntegratedFluidLiquidPump;
import gregtech.api.recipe.check.SimpleCheckRecipeResult;
import gregtech.common.tileentities.machines.multi.HeatPumpMode;

@GameTestHolder(value = Mods.ModIDs.GREG_TECH, templatePrefix = "vfn")
public class RefrigerationTests {
    private record ReturnPump(IGregTechTileEntity controller, IGregTechTileEntity supply,
        MTEIntegratedFluidInputHatch suction, MTEIntegratedFluidOutputHatch delivery) {
        void configure(GameTestHelper h) {
            var pump = (MTEIntegratedFluidLiquidPump)controller.getMetaTileEntity();
            h.assertTrue(pump.checkStructure(true, controller), "Circulation pump formed");
            pump.fixAllIssues();
            pump.setMode(2);
            pump.setTarget(16);
            controller.enableWorking();
        }
    }

    private static ReturnPump returnPump(RemoteMachineSite site, int y, int z, boolean upper) {
        HeatPumpTests.placeSteelCasings(site.world(), site.x(), site.y() + y, site.z() + z);
        var pump = site.place(0, y, z, 5779, NORTH);
        site.assignOwner(pump);
        int serviceRow = z + (upper ? 2 : 0), portRow = z + (upper ? 0 : 1);
        var power = site.place(-1, y, serviceRow, 42, upper ? SOUTH : NORTH);
        site.place(1, y, serviceRow, 15497, upper ? SOUTH : NORTH);
        var suction = (MTEIntegratedFluidInputHatch)site.place(1, y, portRow, 5771, upper ? NORTH : EAST).getMetaTileEntity();
        var delivery = (MTEIntegratedFluidOutputHatch)site.place(-1, y, portRow, 5772, upper ? NORTH : WEST).getMetaTileEntity();
        return new ReturnPump(pump, power, suction, delivery);
    }

    private static MTEIntegratedFluidPipe pipe(RemoteMachineSite site, int x, int y, int z) {
        return (MTEIntegratedFluidPipe)site.place(x, y, z, 5770, NORTH).getMetaTileEntity();
    }

    private static int fill(IGregTechTileEntity injector, String fluid, int maximum, boolean commit) {
        return injector.fill(injector.getFrontFacing().getOpposite(), FluidRegistry.getFluidStack(fluid, maximum), commit);
    }

    private record Plant(HeatPumpTests.ColoredRig hx, ReturnPump cold, ReturnPump hot, IGregTechTileEntity blueFill,
        IGregTechTileEntity redFill) {
        void ready(GameTestHelper h) {
            h.assertTrue(hx.blueInput().getNetwork() != null && hx.red().input().getNetwork() != null
                && hx.blueInput().getNetwork() == cold.delivery().getNetwork() && hx.blueOutput().getNetwork() == cold.suction().getNetwork()
                && hx.red().input().getNetwork() == hot.delivery().getNetwork() && hx.red().output().getNetwork() == hot.suction().getNetwork()
                && Arrays.stream(new Object[]{hx.blueInput().getNetwork(), hx.blueOutput().getNetwork(), hx.red().input().getNetwork(),
                    hx.red().output().getNetwork()}).filter(java.util.Objects::nonNull).distinct().count() == 4, "Four independent live headers");
            h.assertTrue(fill(blueFill, "ic2coolant", 100_000, false) > 0 && fill(redFill, "water", 100_000, false) > 0,
                "Both external GT ports ready to accept the initial charge");
        }

        void startOnBlueSupply(GameTestHelper h, long[] base, int strokeLiters, int offeredCoolantKg) {
            cold.configure(h);
            hot.configure(h);
            var pump = hx.red().pump();
            var tile = pump.getBaseMetaTileEntity();
            pump.setHeatExchangerMode(true);
            pump.setConfiguringHotStream(false);
            pump.setOperatingMode(HeatPumpMode.TARGET_TEMPERATURE);
            pump.setTargetTemperatureDelta(288);
            pump.setFluidAmountPerOperation(strokeLiters);
            h.assertTrue(pump.checkStructure(true, tile) && pump.hasValidHeatExchangerHatches(), "Four-port refrigerator formed");
            pump.fixAllIssues();
            base[0] = 1_000_000L * fill(blueFill, "ic2coolant", offeredCoolantKg, true);
            h.assertTrue(base[0] > 0, "Ambient coolant admitted to the blue inlet");
            tile.enableWorking();
        }

        void fillRedSupply(GameTestHelper h, long[] base) {
            base[1] = 1_000_000L * fill(redFill, "water", 100_000, true);
            h.assertTrue(base[1] > 0, "Ambient water admitted to the red inlet");
        }

        void verifyInventory(GameTestHelper h, long[] base) {
            h.assertEquals(base[0], hx.blueInput().getNetwork().getAmountQ() + hx.blueOutput().getNetwork().getAmountQ(),
                "All blue coolant retained in the two blue headers");
            h.assertEquals(base[1], hx.red().input().getNetwork().getAmountQ() + hx.red().output().getNetwork().getAmountQ(),
                "All red water retained in the two red headers");
        }
    }

    private static Plant place(GameTestHelper h, MetaTileEntityIDs thermalHatch) {
        var site = RemoteMachineSite.at(h, "controller");
        var hx = HeatPumpTests.coloredRig(h, (short) thermalHatch.ID);
        var hot = returnPump(site, 0, -4, false);
        var cold = returnPump(site, 2, 3, true);
        for (int sign : new int[] { -1, 1 }) {
            ForgeDirection inward = sign < 0 ? EAST : WEST;
            for (int z = -3; z <= 1; z++) {
                var header = pipe(site, sign * 2, 0, z);
                if (z > -3) h.assertTrue(header.connect(NORTH) > 0, "Red header joined");
                if (z == -3 || z == 1) h.assertTrue(header.connect(inward) > 0, "Red pump port joined");
            }
            var bottom = pipe(site, sign, 2, 1);
            var bend = pipe(site, sign, 2, 2);
            h.assertTrue(bottom.connect(DOWN) > 0 && bend.connect(NORTH) > 0 && bend.connect(SOUTH) > 0, "Blue return connected");
        }
        var redFill = site.place(-3, 0, -1, 5773, EAST);
        var blueFill = site.place(-2, 2, 1, 5773, EAST);
        h.assertTrue(((MTEIntegratedFluidPipe)site.tile(-2, 0, -1).getMetaTileEntity()).connect(WEST) > 0
            && ((MTEIntegratedFluidPipe)site.tile(-1, 2, 1).getMetaTileEntity()).connect(WEST) > 0, "Commissioning ports connected");

        return new Plant(hx, cold, hot, blueFill, redFill);
    }

    @GameTest(template = "water_line", timeoutTicks = 3400)
    public static void sealedCoolantAndWaterCirculateThroughFourPorts(GameTestHelper h) {
        var plant = place(h, MetaTileEntityIDs.ENERGY_HATCH_MV);
        var cold = plant.cold();
        var hot = plant.hot();
        var hx = plant.hx();
        var pump = hx.red().pump();
        final int strokeLiters = 8;
        var base = new long[2];
        long[] sourceEu = new long[3], previous = new long[2];
        int[] deliveries = new int[2], returns = new int[2];
        int[] ticks = {0};
        boolean[] run = {false};
        h.onEachTick("power and observe both closed returns", () -> {
            if (!run[0]) return;
            sourceEu[0] += VaporOutletTests.acceptMv(hx.red().supply(), NORTH);
            sourceEu[1] += VaporOutletTests.acceptMv(cold.supply(), SOUTH);
            sourceEu[2] += VaporOutletTests.acceptMv(hot.supply(), NORTH);
            var low = new long[] { hx.blueOutput().getNetwork().getAmountQ(), hx.red().output().getNetwork().getAmountQ() };
            for (int i = 0; i < low.length; i++) {
                // A conservative observation: simultaneous opposite transfers can cancel in a tick
                if (low[i] > previous[i]) deliveries[i]++;
                if (low[i] < previous[i]) returns[i]++;
                previous[i] = low[i];
            }
            if (++ticks[0] % 300 == 0) h.recordDiagnostic("Recirculation " + ticks[0] + ": deliveries=" + Arrays.toString(deliveries)
                + ", returns=" + Arrays.toString(returns) + ", blue/red received microkg=" + Arrays.toString(low)
                + ", blue supply/out Pa=" + hx.blueInput().getNetwork().getPressurePa() + "/" + hx.blueOutput().getNetwork().getPressurePa()
                + ", red supply/out Pa=" + hx.red().input().getNetwork().getPressurePa() + "/" + hx.red().output().getNetwork().getPressurePa()
                + ", heat pump=" + pump.getCheckRecipeResult().getDisplayString() + ", circulation="
                + ((MTEIntegratedFluidLiquidPump)cold.controller().getMetaTileEntity()).status() + "/"
                + ((MTEIntegratedFluidLiquidPump)hot.controller().getMetaTileEntity()).status());
        });
        class Interruption {
            long work, blueOutletMass;
            int stableSince;

            void observe() {
                long now = sourceEu[0] - hx.red().supply().getStoredEU();
                long mass = hx.blueOutput().getNetwork().getAmountQ();
                if (now != work || mass != blueOutletMass) stableSince = ticks[0];
                work = now;
                blueOutletMass = mass;
            }
        }
        var interruption = new Interruption();
        h.startSequence().thenWaitUntil(() -> plant.ready(h)).thenExecute(() -> {
            long inletLiters = hx.blueInput().getNetwork().getTopologySnapshot().baseVolume().toWholeLiters();
            // An 8 L bulk sample needs one kg. Only the extra charge can drain before the inlet starves
            int chargeKg = Math.toIntExact((inletLiters + strokeLiters - 1) / strokeLiters + 48);
            plant.startOnBlueSupply(h, base, strokeLiters, chargeKg);
            h.assertEquals(chargeKg * 1_000_000L, base[0], "Entire finite blue charge admitted");
            run[0] = true;
        }).thenIdle(120).thenExecute(() -> {
            h.assertTrue(sourceEu[0] > 0, "Power available while the red inlet is empty");
            h.assertEquals(sourceEu[0], hx.red().supply().getStoredEU(), "Starved exchanger spent no electricity");
            h.assertEquals(0, deliveries[0] + deliveries[1], "Neither outlet received a portion while starved");
            plant.verifyInventory(h, base);
            h.assertEquals(base[0], hx.blueInput().getNetwork().getAmountQ(), "Blue charge stays at its inlet");
            plant.fillRedSupply(h, base);
        }).thenWaitUntil(() -> h.assertTrue(deliveries[0] >= 3 && deliveries[1] >= 3 && returns[0] >= 2 && returns[1] >= 2,
            "Repeated outputs and actual returns on both loops")).thenExecute(() -> {
                plant.verifyInventory(h, base);
                long work = sourceEu[0] - hx.red().supply().getStoredEU();
                h.assertTrue(work > 0 && sourceEu[1] > cold.supply().getStoredEU() && sourceEu[2] > hot.supply().getStoredEU(),
                    "Both circulation pumps and thermal work paid");
                h.recordDiagnostic("Closed flow: ticks=" + ticks[0] + ", cooling work=" + work + " EU, deliveries="
                    + Arrays.toString(deliveries) + ", returns=" + Arrays.toString(returns));
                cold.controller().disableWorking();
                interruption.observe();
                interruption.stableSince = ticks[0];
            }).thenWaitUntil(() -> {
                // Residual pressure may deliver more portions after the return motor stops
                interruption.observe();
                h.assertTrue(hx.blueInput().getNetwork().intakeStrokeTooSmall(strokeLiters, 1),
                    "Waiting for the finite blue supply to fall below one whole coolant portion per stroke");
                h.assertTrue(ticks[0] - interruption.stableSince >= 200, "Waiting for 200 ticks without exchanger work or blue outlet flow");
            }).thenExecute(() -> {
                h.assertTrue(hx.red().supply().getStoredEU() > 0, "Exchanger still powered at the stalled flow");
                plant.verifyInventory(h, base);
                Arrays.fill(deliveries, 0);
                Arrays.fill(returns, 0);
                cold.controller().enableWorking();
            }).thenWaitUntil(() -> h.assertTrue(deliveries[0] > 0 && deliveries[1] > 0 && returns[0] > 0 && returns[1] > 0
                && sourceEu[0] - hx.red().supply().getStoredEU() > interruption.work,
                "Both loops deliver and return again with fresh exchanger work")).thenExecute(() -> {
                plant.verifyInventory(h, base);
                h.recordDiagnostic("Restarted flow: fresh cooling work=" + (sourceEu[0] - hx.red().supply().getStoredEU() - interruption.work)
                    + " EU, deliveries=" + Arrays.toString(deliveries) + ", returns=" + Arrays.toString(returns));
            }).thenSucceed();
    }

    @GameTest(template = "water_line", timeoutTicks = 5000)
    public static void chillerCarriesPoweredWaterLoadBelowAmbient(GameTestHelper h) {
        runPoweredLoad(h, 100_000, LoadControl.ALWAYS_ON);
    }

    @GameTest(template = "water_line", timeoutTicks = 5000)
    public static void chillerCarriesSameLoadWithLimitedCoolant(GameTestHelper h) {
        runPoweredLoad(h, 96, LoadControl.ALWAYS_ON);
    }

    @GameTest(template = "water_line", timeoutTicks = 9000)
    public static void loadThermostatCyclesPaidRefrigeration(GameTestHelper h) {
        runPoweredLoad(h, 100_000, LoadControl.REPEATED_JOBS);
    }

    @GameTest(template = "water_line", timeoutTicks = 4000)
    public static void loadThermostatHoldsWithoutMotorWork(GameTestHelper h) {
        runPoweredLoad(h, 100_000, LoadControl.LIGHT_DUTY);
    }

    private enum LoadControl { ALWAYS_ON, LIGHT_DUTY, REPEATED_JOBS }

    private static void runPoweredLoad(GameTestHelper h, int offeredCoolantKg, LoadControl control) {
        boolean thermostatic = control != LoadControl.ALWAYS_ON;
        var site = RemoteMachineSite.at(h, "controller");
        var plant = place(h, MetaTileEntityIDs.ENERGY_HATCH_EV);
        var hx = plant.hx();
        var suctionWater = site.place(3, 0, -2, 5773, WEST);
        h.assertTrue(((MTEIntegratedFluidPipe)site.tile(2, 0, -2).getMetaTileEntity()).connect(EAST) > 0, "Hot-side makeup port connected");
        var load = pipe(site, 3, 2, 1);
        var far = pipe(site, 3, 2, 2);
        var heater = site.place(3, 2, 0, 5776, NORTH);
        var loadFill = site.place(4, 2, 1, 5773, WEST);
        for (int z = 1; z <= 2; z++) {
            site.place(2, 2, z, 5775, EAST);
            h.assertTrue(((MTEIntegratedFluidPipe)site.tile(1, 2, z).getMetaTileEntity()).connect(EAST) > 0
                && (z == 1 ? load : far).connect(WEST) > 0, "Isolated water load contacts blue outlet");
        }
        if (control == LoadControl.REPEATED_JOBS) {
            var coldRail = pipe(site, 1, 3, 2);
            var loadRail = pipe(site, 3, 3, 2);
            site.place(2, 3, 2, 5775, EAST);
            h.assertTrue(coldRail.connect(DOWN) > 0 && loadRail.connect(DOWN) > 0
                && coldRail.connect(EAST) > 0 && loadRail.connect(WEST) > 0, "Third thermal contact for repeated jobs");
        }
        h.assertTrue(load.connect(EAST) > 0 && load.connect(NORTH) > 0 && far.connect(NORTH) > 0, "Heated load connected");
        var reject = pipe(site, 4, 0, -1);
        site.place(3, 0, -1, 5775, EAST);
        var sinkFill = site.place(5, 0, -1, 5773, WEST);
        h.assertTrue(((MTEIntegratedFluidPipe)site.tile(2, 0, -1).getMetaTileEntity()).connect(EAST) > 0
            && reject.connect(WEST) > 0 && reject.connect(EAST) > 0, "Red outlet rejects heat to separate water");
        var loadMeter = new AmbientTests.AmbientMeter(h, load::getNetwork);
        var sinkMeter = new AmbientTests.AmbientMeter(h, reject::getNetwork);
        var blueIn = new AmbientTests.AmbientMeter(h, hx.blueInput()::getNetwork);
        var blueOut = new AmbientTests.AmbientMeter(h, hx.blueOutput()::getNetwork);
        var redIn = new AmbientTests.AmbientMeter(h, hx.red().input()::getNetwork);
        var redOut = new AmbientTests.AmbientMeter(h, hx.red().output()::getNetwork);
        double room = IFNAmbientTemperature.getAmbientTemperature(h.getWorld());
        double setpoint = room - 0.25;
        long[] base = new long[2];
        record Cutoff(int tick, long heat, long motor, long circulation, long blue, long red, long load, long sink) {}
        class Reading {
            boolean warming, operating;
            int ticks, below, windows, operatingTicks;
            long supplied, chiller, cold, hot, sinkMass, controlStart, controlHeat;
            long heat0, chiller0, cold0, hot0, load0, sink0;
            long blue0, red0, ambient0, ambientIn0;
            Cutoff lastCutoff;
            int cycles, offTicks;
            boolean previouslyEnabled;
            long previousWork;
            double minK, maxK;
            void observeControl() {
                boolean enabled = hx.red().pump().getBaseMetaTileEntity().isAllowedToWork();
                double kelvin = load.getNetwork().getTemperature();
                long motor = work();
                if (!enabled && !previouslyEnabled && operatingTicks > 0) {
                    h.assertEquals(previousWork, motor, "Idle thermal motor cannot charge between cover updates");
                    offTicks++;
                }
                minK = Math.min(minK, kelvin);
                maxK = Math.max(maxK, kelvin);
                if (lastCutoff != null && enabled && !previouslyEnabled)
                    h.assertTrue(kelvin >= setpoint - 0.02, "The warm load restarts refrigeration");
                if (previouslyEnabled && !enabled && motor > 0) {
                    h.assertTrue(kelvin <= setpoint + 0.02, "The cold load stops refrigeration");
                    var now = new Cutoff(operatingTicks, heat(), motor, coldWork() + hotWork(),
                        blueEnergyWithoutAmbient(), redEnergyWithoutAmbient(), loadMeter.withoutAmbient(load.getNetwork()),
                        sinkMeter.withoutAmbient(reject.getNetwork()));
                    if (lastCutoff != null) {
                        long heatIn = now.heat - lastCutoff.heat, paid = now.motor - lastCutoff.motor;
                        long circ = now.circulation - lastCutoff.circulation;
                        long db = now.blue - lastCutoff.blue, dr = now.red - lastCutoff.red;
                        long dl = now.load - lastCutoff.load, ds = now.sink - lastCutoff.sink;
                        h.assertEquals((heatIn + paid + circ) * 1_000_000L, db + dr + dl + ds, "Complete cutoff-to-cutoff energy balance");
                        h.assertTrue(heatIn > 0 && paid > 0 && offTicks > 0 && heatIn * 1_000_000L > dl,
                            "Cycle includes actual heater load, paid refrigeration and an unpaid stop");
                        h.assertTrue(minK <= setpoint && maxK >= setpoint, "Load crosses the actual detector setpoint each cycle");
                        cycles++;
                        h.recordDiagnostic("Load thermostat cycle " + cycles + ": ticks=" + (now.tick - lastCutoff.tick)
                            + ", fully off ticks=" + offTicks + ", load range K=" + minK + ".." + maxK
                            + ", load heat/motor/circulation EU=" + heatIn + "/" + paid + "/" + circ
                            + ", ambient-corrected inventory delta EU (blue/red/load/sink)="
                            + db / 1e6 + "/" + dr / 1e6 + "/" + dl / 1e6 + "/" + ds / 1e6);
                    }
                    lastCutoff = now;
                    offTicks = 0;
                    minK = maxK = kelvin;
                }
                previousWork = motor;
                previouslyEnabled = enabled;
            }
            void tick() {
                if (!warming && !operating) return;
                ticks++;
                boolean heatPulse = operating && control == LoadControl.REPEATED_JOBS && operatingTicks >= 1000
                    && (operatingTicks - 1000) % 1500 < 96;
                if (warming || heatPulse || ticks % 40 == 0) supplied += VaporOutletTests.acceptMv(heater, NORTH);
                if (operating) {
                    var supply = hx.red().supply();
                    // One EV packet every four ticks caps the average supply at 512 EU/t
                    if (ticks % 4 == 0 && supply.getEUCapacity() - supply.getStoredEU() >= 2048)
                        chiller += 2048L * supply.injectEnergyUnits(NORTH, 2048, 1);
                    cold += VaporOutletTests.acceptMv(plant.cold().supply(), SOUTH);
                    hot += VaporOutletTests.acceptMv(plant.hot().supply(), NORTH);
                    if (thermostatic) observeControl();
                    if (load.getNetwork().getTemperature() < room - 0.25) below++;
                    else below = 0;
                    if (below == 0) windows = 0;
                    if (operatingTicks > 0 && operatingTicks % 800 == 0) {
                        long blueDelta = blueEnergyWithoutAmbient() - blue0, redDelta = redEnergyWithoutAmbient() - red0;
                        long extracted = removed() + (coldWork() - cold0) * 1_000_000L - blueDelta;
                        long delivered = rejected() + redDelta - (hotWork() - hot0) * 1_000_000L;
                        long electricalWork = (work() - chiller0) * 1_000_000L;
                        h.assertEquals(electricalWork, delivered - extracted, "Both fluid loops account for exactly the thermal motor work");
                        boolean active = below >= 800 && heat() > heat0 && work() > chiller0 && coldWork() > cold0 && hotWork() > hot0
                            && removed() > 0 && rejected() > 0 && extracted > 0 && delivered > 0;
                        windows = active ? windows + 1 : 0;
                        h.recordDiagnostic("800 ticks under load: water=" + load.getNetwork().getTemperature()
                            + " K, heater=" + (heat() - heat0) + " EU, cooling work=" + (work() - chiller0)
                            + " EU, cold/hot pumps=" + (coldWork()-cold0) + "/" + (hotWork()-hot0) + " EU, removed="
                            + removed() + ", rejected=" + rejected() + " microEU, consecutive active windows=" + windows);
                        h.recordDiagnostic("Whole chiller window ending at operating tick " + operatingTicks + " [EU]: extracted from blue=" + extracted / 1e6
                            + ", delivered to red=" + delivered / 1e6 + ", blue/red inventory change without ambient="
                            + blueDelta / 1e6 + "/" + redDelta / 1e6 + ", gross ambient in/out="
                            + (ambientIn() - ambientIn0) / 1e6 + "/" + (ambientIn() - ambientIn0 - (ambient() - ambient0)) / 1e6);
                    }
                    if (operatingTicks++ % 800 == 0 && (thermostatic || windows < 2)) {
                        heat0 = heat(); chiller0 = work(); cold0 = coldWork(); hot0 = hotWork();
                        load0 = loadMeter.withoutAmbient(load.getNetwork());
                        sink0 = sinkMeter.withoutAmbient(reject.getNetwork());
                        blue0 = blueEnergyWithoutAmbient(); red0 = redEnergyWithoutAmbient(); ambient0 = ambient(); ambientIn0 = ambientIn();
                    }
                }
                if (ticks % 500 == 0) {
                    h.recordDiagnostic("Water load t=" + ticks + ", load K=" + load.getNetwork().getTemperature()
                    + ", sink K=" + reject.getNetwork().getTemperature() + ", blue exit K=" + hx.blueOutput().getNetwork().getTemperature()
                    + ", red exit K=" + hx.red().output().getNetwork().getTemperature() + ", work=" + work() + ", pumps="
                    + coldWork() + "/" + hotWork() + ", blue/red supply Pa=" + hx.blueInput().getNetwork().getPressurePa() + "/"
                    + hx.red().input().getNetwork().getPressurePa()
                    + ", outlet Pa=" + hx.blueOutput().getNetwork().getPressurePa() + "/" + hx.red().output().getNetwork().getPressurePa()
                    + ", blue/red inlet microkg=" + hx.blueInput().getNetwork().getAmountQ() + "/" + hx.red().input().getNetwork().getAmountQ()
                    + ", below ticks=" + below + ", enabled=" + hx.red().pump().getBaseMetaTileEntity().isAllowedToWork()
                    + ", controller=" + hx.red().pump().getCheckRecipeResult().getDisplayString()
                    + (thermostatic ? ", load detector/control signal=" + site.tile(3, 2, 1).getOutputRedstoneSignal(UP)
                        + "/" + hx.red().pump().getBaseMetaTileEntity().getInputRedstoneSignal(UP) + ", full cycles=" + cycles : ""));
                }
            }
            long heat() { return supplied - heater.getStoredEU(); }
            long work() { return chiller - hx.red().supply().getStoredEU(); }
            long coldWork() { return cold - plant.cold().supply().getStoredEU(); }
            long hotWork() { return hot - plant.hot().supply().getStoredEU(); }
            long removed() { return (heat() - heat0) * 1_000_000L + load0 - loadMeter.withoutAmbient(load.getNetwork()); }
            long rejected() { return sinkMeter.withoutAmbient(reject.getNetwork()) - sink0; }
            long blueEnergyWithoutAmbient() {
                return blueIn.withoutAmbient(hx.blueInput().getNetwork()) + blueOut.withoutAmbient(hx.blueOutput().getNetwork());
            }
            long redEnergyWithoutAmbient() {
                return redIn.withoutAmbient(hx.red().input().getNetwork()) + redOut.withoutAmbient(hx.red().output().getNetwork());
            }
            long ambient() {
                return blueIn.heatMicroEu() + blueOut.heatMicroEu() + redIn.heatMicroEu() + redOut.heatMicroEu()
                    + loadMeter.heatMicroEu() + sinkMeter.heatMicroEu();
            }
            long ambientIn() {
                return blueIn.receivedMicroEu() + blueOut.receivedMicroEu() + redIn.receivedMicroEu() + redOut.receivedMicroEu()
                    + loadMeter.receivedMicroEu() + sinkMeter.receivedMicroEu();
            }
        }
        var read = new Reading();
        h.onEachTick("meter the independent heat load and refrigerator", read::tick);
        h.startSequence().thenWaitUntil(() -> {
            plant.ready(h);
            h.assertTrue(fill(loadFill, "water", 2, false) == 2 && fill(sinkFill, "water", 100_000, false) > 0
                && fill(suctionWater, "water", 64, false) == 64, "External baths and hot-side makeup port ready");
        }).thenExecute(() -> {
            h.assertEquals(2, fill(loadFill, "water", 2, true), "Two kg water load");
            read.sinkMass = 1_000_000L * fill(sinkFill, "water", 100_000, true);
            h.assertTrue(Math.abs(reject.getNetwork().getTemperature() - room) < 0.1, "Rejection bath starts at room temperature");
            read.warming = true;
        }).thenWaitUntil(() -> h.assertTrue(load.getNetwork().getTemperature() >= room + 0.02, "Water warmed past local ambient"))
            .thenExecute(() -> {
                read.warming = false;
                read.controlStart = loadMeter.withoutAmbient(load.getNetwork());
                read.controlHeat = read.heat();
            }).thenIdle(40).thenExecute(() -> {
                h.assertEquals((read.heat() - read.controlHeat) * 1_000_000L,
                    loadMeter.withoutAmbient(load.getNetwork()) - read.controlStart, "No refrigeration before the loops start");
                plant.startOnBlueSupply(h, base, 2, offeredCoolantKg);
                h.recordDiagnostic("Installed blue coolant charge: " + base[0] / 1e6 + " kg");
                plant.fillRedSupply(h, base);
                int prime = fill(suctionWater, "water", 64, true);
                h.assertEquals(64, prime, "Hot header charged once by the return pump");
                base[1] += 1_000_000L * prime;
            }).thenWaitUntil(() -> {
                if (offeredCoolantKg == 96) h.assertEquals(SimpleCheckRecipeResult.ofFailure("vfn_blue_inlet_portion"),
                    hx.red().pump().getCheckRecipeResult(), "Terminal identifies the undersized blue portion");
            }).thenExecute(() -> {
                if (offeredCoolantKg == 96) {
                    h.assertEquals(0L, hx.blueOutput().getNetwork().getAmountQ(), "No sub-portion transfer");
                    int added = fill(plant.blueFill(), "ic2coolant", 14_000 - 96, true);
                    h.assertEquals(14_000 - 96, added, "Top up through the ordinary GT boundary");
                    base[0] += 1_000_000L * added;
                    h.recordDiagnostic("Blue charge after top-up: " + base[0] / 1e6 + " kg");
                }
                if (thermostatic) ChillerThermostat.install(h, site, hx.red().pump().getBaseMetaTileEntity(), setpoint);
                read.operating = true;
            }).thenWaitUntil(() -> {
                switch (control) {
                    case ALWAYS_ON -> h.assertTrue(read.windows >= 2, "Two successive active refrigeration windows under load");
                    case REPEATED_JOBS -> h.assertTrue(read.cycles >= 3, "Three full load-controlled service cycles");
                    case LIGHT_DUTY -> {
                        h.assertTrue(read.lastCutoff != null && !read.previouslyEnabled && read.offTicks >= 800
                            && read.below >= 800, "Load stays cold for 800 ticks without restarting the motor");
                        h.assertEquals(read.lastCutoff.motor, read.work(), "No motor debit during standby");
                        h.assertTrue(read.heat() - read.lastCutoff.heat >= 2560, "Heater delivered its full standby load");
                    }
                }
            })
            .thenExecute(() -> {
                plant.verifyInventory(h, base);
                h.assertEquals(2_000_000L, load.getNetwork().getAmountQ(), "Water load remains sealed");
                h.assertEquals(read.sinkMass, reject.getNetwork().getAmountQ(), "Water rejection bath remains sealed");
                if (thermostatic) return;
                h.assertTrue(read.heat() > read.heat0, "Load continued producing heat during the hold");
                h.recordDiagnostic("Refrigerator held load below " + (room - .25) + " K for " + read.below + " ticks; final 800-tick window: water="
                    + load.getNetwork().getTemperature() + " K, heater=" + (read.heat() - read.heat0) + " EU, removed="
                    + read.removed() + " microEU, hot sink received=" + read.rejected() + " microEU, chiller="
                    + (read.work() - read.chiller0) + " EU, circulation=" + (read.coldWork()-read.cold0 + read.hotWork()-read.hot0) + " EU");
            }).thenSucceed();
    }
}
