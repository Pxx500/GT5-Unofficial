package gregtech.common.tileentities.machines.multi;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import gregtech.api.metatileentity.implementations.integratedfluid.IFNTestSupport;
import gregtech.api.metatileentity.implementations.integratedfluid.state.IFNCanonicalState;
import gregtech.common.tileentities.machines.multi.heatpump.HeatPumpMachineProcessState;

class HeatPumpMachineProcessStateTest {

    @ParameterizedTest
    @ValueSource(ints = { -1, 1 })
    void reportsUsefulHeatPerWholeEuActuallyPaid(int direction) {
        double initialKelvin = batch(450).temperature();
        var state = batch(initialKelvin + direction * 0.001);
        long before = saved(state).getLong("pumpMicroEu");
        long[] debit = { 0 };
        assertEquals(1L, state.advance(direction > 0 ? 300 : 500, 128, eu -> {
            debit[0] += eu;
            return true;
        }));
        long heat = direction * (saved(state).getLong("pumpMicroEu") - before);
        assertTrue(state.ready() && heat > 0 && heat < 1_000_000L);
        assertEquals(heat / (1e6 * debit[0]), state.metrics().effectiveCop(), 1e-6);
    }

    @Test
    void interruptedBatchResumesWithThePaidHeatAndOriginalTarget() {
        var running = batch(470);
        assertEquals(128, running.advance(300, 128, work -> true));
        assertFalse(running.ready());
        var resumed = new HeatPumpMachineProcessState();
        resumed.load(saved(running));
        assertEquals(running.temperature(), resumed.temperature());
        assertEquals(running.advance(300, 100_000, work -> true), resumed.advance(300, 100_000, work -> true));
        assertTrue(resumed.ready());
        assertEquals(470, resumed.temperature(), 1e-6);
        assertEquals(saved(running), saved(resumed));
        assertEquals(0, resumed.advance(300, 100_000, work -> fail("Finished batch billed again")));
    }

    @Test
    void thermostatUsesInletSubstanceBeforeTakingTheFirstCharge() {
        var source = IFNTestSupport.newNetwork(IFNTestSupport.waterFluid(), 10000, 0, 20);
        var pump = new HeatPumpMachineProcessState();
        var intake = new HeatPumpMachineProcessState.Intake(source, 1000, 1, false);
        source.replaceCanonicalState(IFNCanonicalState.fromRaw("oxygen", 10_000_000, 3_251_000_000_000L));
        assertFalse(pump.fill(intake, 800, 0, 0));
        assertEquals(10_000_000, source.getAmountQ());
        source.replaceCanonicalState(IFNCanonicalState.fromRaw("water", 10_000_000, 10_423_434_875_000L));
        assertTrue(pump.fill(intake, 800, 0, 0));
        assertTrue(pump.advance(300, 10_000_000, eu -> true) > 0);
        assertTrue(pump.ready());
        assertEquals(800, pump.temperature(), 0.001);
    }

    @Test
    void decliningTheElectricalDebitLeavesAllFluidAndWorkUnchanged() {
        var state = batch(470);
        assertEquals(128, state.advance(300, 128, eu -> true));
        var paidMetrics = state.metrics();
        var before = saved(state);
        assertEquals(0, state.advance(400, 128, work -> false));
        assertEquals(paidMetrics, state.metrics());
        assertEquals(before, saved(state));
        assertEquals(0, state.advance(300, 0, work -> fail("No power to draw")));
        assertEquals(before, saved(state));
    }

    @Test
    void coolingBelowReservoirSpendsElectricityAndRemovesHeat() {
        var state = batch(280);
        long before = saved(state).getLong("pumpMicroEu");
        long cost = state.advance(300, 1_000_000, work -> true);
        assertTrue(state.ready());
        assertTrue(cost > 0);
        assertEquals(280, state.temperature(), 1e-5);
        long removed = before - saved(state).getLong("pumpMicroEu");
        assertTrue(removed > 0 && removed <= 14_000_000L * cost);
    }

    @Test
    void splitInletMustOvercomeBothHeelsBeforeTakingFluid() {
        var water = IFNTestSupport.waterFluid();
        var source = IFNTestSupport.newNetwork(water, 10000, 0, 20);
        IFNTestSupport.restoreDrySteamAt475K(source, 0.5);
        var pump = new HeatPumpMachineProcessState();
        var heels = new NBTTagCompound();
        // A 1 kg steam heel at 475 K in the blue working chamber provides about 2.19 bar
        heels.setString("pumpPartnerSubstance", "water");
        heels.setLong("pumpPartnerMicroKg", 1_000_000);
        heels.setLong("pumpPartnerMicroEu", 2_242_506_000_000L);
        pump.load(heels);
        var before = saved(pump);
        var sourceBefore = source.getCanonicalState();
        var intake = new HeatPumpMachineProcessState.Intake(source, 100, 0.5, false);
        assertTrue(pump.inletPressureTooLow(intake));
        assertFalse(pump.fillForPower(intake, 128, true));
        assertEquals(before, saved(pump));
        assertEquals(sourceBefore.substanceAmount().rawUnits(), source.getAmountQ());
        assertEquals(sourceBefore.totalEnergy().rawUnits(), source.getCanonicalState().totalEnergy().rawUnits());

        IFNTestSupport.restoreDrySteamAt475K(source, 4);
        sourceBefore = source.getCanonicalState();
        assertFalse(pump.inletPressureTooLow(intake));
        assertTrue(pump.fillForPower(intake, 128, true));
        var charged = saved(pump);
        assertTrue(charged.getLong("pumpMicroKg") > 0);
        assertTrue(charged.getLong("pumpPartnerMicroKg") > heels.getLong("pumpPartnerMicroKg"));
        assertEquals(sourceBefore.substanceAmount().rawUnits() + heels.getLong("pumpPartnerMicroKg"),
            source.getAmountQ() + charged.getLong("pumpMicroKg") + charged.getLong("pumpPartnerMicroKg"));
        assertEquals(sourceBefore.totalEnergy().rawUnits() + heels.getLong("pumpPartnerMicroEu"),
            source.getCanonicalState().totalEnergy().rawUnits() + charged.getLong("pumpMicroEu")
                + charged.getLong("pumpPartnerMicroEu"));
    }

    @ParameterizedTest
    @EnumSource(value = HeatPumpMachineProcessState.Layout.class, names = { "SINGLE", "SPLIT" })
    void admittedFluidWithinToleranceMovesWithoutElectricity(HeatPumpMachineProcessState.Layout layout) {
        var water = IFNTestSupport.waterFluid();
        var source = IFNTestSupport.newNetwork(water, 10000, 0, 20);
        var out = IFNTestSupport.newNetwork(water, 10000, 0, 20);
        var out2 = IFNTestSupport.newNetwork(water, 10000, 0, 20);
        var wet = IFNCanonicalState.fromRaw("water", 10_000_000, 10_423_434_875_000L);
        source.replaceCanonicalState(wet);
        var pump = new HeatPumpMachineProcessState();
        var intake = new HeatPumpMachineProcessState.Intake(source, 100,
            layout == HeatPumpMachineProcessState.Layout.SPLIT ? 0.5 : 1, false);
        assertTrue(pump.fill(intake, 350, 150, 150));
        assertEquals(layout, pump.layout());
        assertTrue(pump.ready());
        assertEquals(0, pump.advance(300, 128, eu -> fail("No conditioning requested")));
        assertTrue(pump.discharge(out, out2));
        assertFalse(pump.active());
        assertTrue(out.getAmountQ() > 0);
        assertEquals(layout != HeatPumpMachineProcessState.Layout.SINGLE, out2.getAmountQ() > 0);
        var heel = saved(pump);
        long mass = heel.getLong("pumpMicroKg") + heel.getLong("pumpPartnerMicroKg");
        long energy = heel.getLong("pumpMicroEu") + heel.getLong("pumpPartnerMicroEu");
        for (var network : List.of(source, out, out2)) {
            mass += network.getAmountQ();
            energy += network.getCanonicalState().totalEnergy().rawUnits();
        }
        assertEquals(wet.substanceAmount().rawUnits(), mass);
        assertEquals(wet.totalEnergy().rawUnits(), energy);
    }

    @Test
    void backpressureUsesThePhysicalPortColorOfTheSavedBatch() {
        var tag = saved(batch(470));
        tag.setBoolean("pumpSplit", true);
        tag.setBoolean("pumpOutputReady", true);
        tag.setBoolean("pumpBluePrimary", true);
        tag.setString("pumpPartnerSubstance", "water");
        tag.setLong("pumpPartnerMicroKg", tag.getLong("pumpMicroKg"));
        tag.setLong("pumpPartnerMicroEu", tag.getLong("pumpMicroEu"));
        var pump = new HeatPumpMachineProcessState();
        pump.load(tag);
        var water = IFNTestSupport.waterFluid();
        var high = IFNTestSupport.newNetwork(water, 1000, 0, 20);
        IFNTestSupport.restoreDrySteamAt475K(high, 3);
        var low = IFNTestSupport.newNetwork(water, 1000, 0, 20);
        var secondHigh = IFNTestSupport.newNetwork(water, 1000, 0, 20);
        IFNTestSupport.restoreDrySteamAt475K(secondHigh, 3);
        assertEquals(HeatPumpMachineProcessState.PressureBlock.BOTH, pump.blockedOutlet(high, secondHigh));
        assertEquals(HeatPumpMachineProcessState.PressureBlock.BLUE, pump.blockedOutlet(high, low));
        assertEquals(HeatPumpMachineProcessState.PressureBlock.RED, pump.blockedOutlet(low, high));
        secondHigh.clearFluid();
        assertEquals(HeatPumpMachineProcessState.PressureBlock.NONE, pump.blockedOutlet(low, secondHigh));
    }

    private static HeatPumpMachineProcessState batch(double target) {
        var tag = new NBTTagCompound();
        tag.setString("pumpSubstance", "water");
        tag.setLong("pumpMicroKg", 100_000);
        tag.setLong("pumpMicroEu", 220_379_350_000L);
        tag.setBoolean("pumpBatchActive", true);
        tag.setDouble("pumpBatchTargetK", target);
        var state = new HeatPumpMachineProcessState();
        state.load(tag);
        return state;
    }

    private static NBTTagCompound saved(HeatPumpMachineProcessState state) {
        var tag = new NBTTagCompound();
        state.save(tag);
        return tag;
    }
}
