package gregtech.api.metatileentity.implementations.integratedfluid.thermodynamics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class CoupledFlowTest {

    private static final BigDecimal STROKE = BigDecimal.valueOf(40);

    private static ClosedFluidChamber steam(double mass, double liters, double t) {
        return inventory(PureFluid.water(), mass, liters, t);
    }

    private static ClosedFluidChamber inventory(PureFluid fluid, double mass, double liters, double t) {
        var volume = ChamberVolume.rigid(liters);
        var kg = BigDecimal.valueOf(mass);
        return ClosedFluidChamber.of(fluid, kg, volume,
            kg.multiply(BigDecimal.valueOf(fluid.specificTotalEnergyAtTemperature(volume, mass, t))));
    }

    @Test
    void conditionsOnlyTwoIndependentlyMeteredStreams() {
        var a = steam(1, 200, 580);
        var b = steam(0.5, 200, 570);
        var receiver = steam(3, 5000, 510);
        var other = ClosedFluidChamber.empty(PureFluid.water(), 1000);
        var passiveA = a.meteredTransferTo(receiver, STROKE, Double.MAX_VALUE);
        var passiveB = b.meteredTransferTo(other, STROKE, Double.MAX_VALUE);
        for (boolean heating : new boolean[] { true, false }) {
            double target = heating ? 590 : 550;
            var flow = a.conditionFlowPair(receiver, b, other, 40, target, heating, 50000, 0, 0);
            assertNotNull(flow);
            assertEquals(target, flow.primaryTemperatureK(), 0.001);
            assertTrue(Math.abs(flow.primary().receiver().state().temperatureKelvin() - target) > 10);
            assertTrue(flow.workEu() > 0 && flow.workEu() <= 50000);
            assertTrue(flow.usefulHeatEu() > 0);
            assertTrue(flow.primary().transferredMassKg().compareTo(flow.partner().transferredMassKg()) > 0);
            var q = BigDecimal.valueOf(heating ? flow.usefulHeatEu() : -flow.usefulHeatEu());
            checkLeg(a, receiver, passiveA, flow.primary(), q);
            checkLeg(b, other, passiveB, flow.partner(), BigDecimal.valueOf(flow.workEu()).subtract(q));
        }
    }

    private static void checkLeg(ClosedFluidChamber inlet, ClosedFluidChamber outlet,
        ClosedFluidChamber.FluidTransfer passive, ClosedFluidChamber.FluidTransfer moved, BigDecimal q) {
        assertEquals(0, passive.transferredMassKg().compareTo(moved.transferredMassKg()));
        assertEquals(0, passive.transportedEnergyEu().compareTo(inlet.totalEnergyEu().subtract(moved.source().totalEnergyEu())));
        assertEquals(0, outlet.totalEnergyEu().add(passive.transportedEnergyEu()).add(q).compareTo(moved.receiver().totalEnergyEu()));
        assertTrue(moved.source().pressurePa() >= moved.receiver().pressurePa());
    }

    @Test
    void limitedWorkAndTargetCopUseTheUnmixedStreams() {
        var a = steam(1, 200, 580);
        var b = steam(0.5, 200, 570);
        var left = ClosedFluidChamber.empty(PureFluid.water(), 1000);
        var right = ClosedFluidChamber.empty(PureFluid.water(), 1000);
        var limited = a.conditionFlowPair(left, b, right, 40, 630, true, 10, 0, 0);
        assertNotNull(limited);
        assertTrue(limited.workEu() > 0 && limited.workEu() <= 10 && limited.primaryTemperatureK() < 630);
        var stopped = a.conditionFlowPair(left, b, right, 40, 630, true, 50000, 20, 0);
        assertNotNull(stopped);
        assertEquals(20, stopped.primaryTemperatureK() / (stopped.primaryTemperatureK() - stopped.partnerTemperatureK()), 0.001);
        assertTrue(stopped.primaryTemperatureK() < 630);
    }

    @Test
    void postConditioningHeadLimitsAnOtherwiseAdmissibleSteamStroke() {
        var a = steam(1, 200, 580);
        var b = steam(0.5, 200, 570);
        var left = steam(0.6, 200, 540);
        var right = ClosedFluidChamber.empty(PureFluid.water(), 1000);
        var flow = a.conditionFlowPair(left, b, right, 40, 630, true, 50000, 0, 0);
        assertNotNull(flow);
        assertTrue(flow.primaryTemperatureK() < 629 && flow.usefulHeatEu() > 0);
        assertEquals(flow.primary().source().pressurePa(), flow.primary().receiver().pressurePa(), 0.001);
    }

    @Test
    void cubicPartnerReceivesItsOwnStreamEnergyAndComplementaryHeat() {
        var a = steam(1, 200, 580);
        var b = inventory(PureFluid.nitrogen(), 5, 200, 300);
        var left = ClosedFluidChamber.empty(PureFluid.water(), 1000);
        var right = ClosedFluidChamber.empty(PureFluid.nitrogen(), 1000);
        var flow = a.conditionFlowPair(left, b, right, 40, 550, false, 5000, 0, 0);
        assertNotNull(flow);
        assertTrue(flow.partnerTemperatureK() > 0 && flow.usefulHeatEu() > 0);
        checkLeg(b, right, b.meteredTransferTo(right, STROKE, Double.MAX_VALUE), flow.partner(),
            BigDecimal.valueOf(flow.workEu()).add(BigDecimal.valueOf(flow.usefulHeatEu())));
    }

    @Test
    void directionalToleranceUsesTheMeteredGasAndDoesNotShiftThePaidTarget() {
        var a = steam(1, 200, 580);
        var b = steam(0.5, 200, 570);
        var left = ClosedFluidChamber.empty(PureFluid.water(), 1000);
        var right = ClosedFluidChamber.empty(PureFluid.water(), 1000);
        var passive = a.conditionFlowPair(left, b, right, 40, 558, false, 0, 0, 5);
        assertNotNull(passive);
        assertEquals(580, a.state().temperatureKelvin(), 0.001);
        assertEquals(561.828, passive.primaryTemperatureK(), 0.001);
        assertEquals(0, passive.workEu());
        assertEquals(0, passive.usefulHeatEu());
        checkLeg(a, left, a.meteredTransferTo(left, STROKE, Double.MAX_VALUE), passive.primary(), BigDecimal.ZERO);
        checkLeg(b, right, b.meteredTransferTo(right, STROKE, Double.MAX_VALUE), passive.partner(), BigDecimal.ZERO);
        assertNull(a.conditionFlowPair(left, b, right, 40, 580, true, 0, 0, 5));
        var paid = a.conditionFlowPair(left, b, right, 40, 580, true, 50000, 0, 5);
        assertNotNull(paid);
        assertTrue(paid.workEu() > 0);
        assertEquals(580, paid.primaryTemperatureK(), 0.001);
    }

    @Test
    void oneBarSteamCrossesTheLatentIntervalAtTheReferenceBoilingPoint() {
        var water = PureFluid.water();
        // Independent of the forward stream calculation: h_liquid = 0 and h_vapor = 2257000 at 373.15 K
        assertEquals(363.15, water.streamKelvin(-41800, 100000), 1e-6);
        assertEquals(373.15, water.streamKelvin(100000, 100000), 1e-6);
        assertEquals(373.15, water.streamKelvin(2100000, 100000), 1e-6);
        assertEquals(383.15, water.streamKelvin(2277100, 100000), 1e-6);
    }

    @Test
    void coolingDrySteamCanAdmitAWetOutletWithoutLosingTotalEntropy() {
        var a = steam(1, 200, 470);
        var b = inventory(PureFluid.water(), 100, 103, 310);
        var left = ClosedFluidChamber.empty(PureFluid.water(), 500);
        var right = ClosedFluidChamber.empty(PureFluid.water(), 1000);
        var dry = a.meteredTransferTo(left, STROKE, Double.MAX_VALUE);
        assertEquals(1, dry.receiver().state().vaporMassFraction(), 1e-12);
        var flow = a.conditionFlowPair(left, b, right, 40, 400, false, 2000000, 0, 0);
        assertNotNull(flow);
        var wet = flow.primary().receiver().state();
        assertTrue(wet.vaporMassFraction() > 0 && wet.liquidMassFraction() > 0);
        assertTrue(flow.workEu() > 0 && flow.usefulHeatEu() > 0);
        assertTrue(entropy(flow.primary().source(), flow.primary().receiver(), flow.partner().source(),
            flow.partner().receiver()).compareTo(entropy(a, b, left, right)) >= 0);
    }

    @Test
    void headAndEnergyBalanceDoNotLicenseAnEntropyDecreasingCandidate() {
        var a = steam(1, 200, 600);
        var left = steam(8, 2000, 600);
        var b = inventory(PureFluid.nitrogen(), 10, 400, 200);
        var right = inventory(PureFluid.nitrogen(), 80, 4000, 200);
        var primary = a.meteredTransferTo(left, STROKE, Double.MAX_VALUE);
        var partner = b.meteredTransferTo(right, STROKE, Double.MAX_VALUE);
        var before = entropy(a, left, b, right);
        assertTrue(entropy(primary.source(), primary.receiver(), partner.source(), partner.receiver()).compareTo(before) >= 0);
        // Move 30000 EU to the hot leg for only one EU of work
        var hot = addToPort(primary, 30000);
        var cold = addToPort(partner, -29999);
        var energyBefore = a.totalEnergyEu().add(b.totalEnergyEu()).add(left.totalEnergyEu()).add(right.totalEnergyEu());
        var energyAfter = hot.source().totalEnergyEu().add(hot.receiver().totalEnergyEu())
            .add(cold.source().totalEnergyEu()).add(cold.receiver().totalEnergyEu());
        assertEquals(0, energyAfter.subtract(energyBefore).compareTo(BigDecimal.ONE));
        assertTrue(hot.source().pressurePa() > hot.receiver().pressurePa());
        assertTrue(cold.source().pressurePa() > cold.receiver().pressurePa());
        var delta = entropy(hot.source(), hot.receiver(), cold.source(), cold.receiver()).subtract(before);
        assertEquals(-57.905, delta.doubleValue(), 0.001);
        var proposal = new ClosedFluidChamber.FlowPair(hot, cold, 1, 30000,
            streamK(hot, 30000), streamK(cold, -29999));
        assertNull(proposal.conservingEntropy(before));
    }

    private static BigDecimal entropy(ClosedFluidChamber... chambers) {
        var sum = BigDecimal.ZERO;
        for (var c : chambers) {
            if (!c.isEmpty()) sum = sum.add(c.massKg().multiply(BigDecimal.valueOf(c.state().specificEntropyEuPerKgKelvin())));
        }
        return sum;
    }

    private static ClosedFluidChamber.FluidTransfer addToPort(ClosedFluidChamber.FluidTransfer move, long q) {
        return new ClosedFluidChamber.FluidTransfer(move.source(), move.receiver().withHeat(BigDecimal.valueOf(q)),
            move.transferredMassKg(), move.transportedEnergyEu(), 0, false);
    }

    private static double streamK(ClosedFluidChamber.FluidTransfer move, long q) {
        double h = (move.transportedEnergyEu().doubleValue() + q) / move.transferredMassKg().doubleValue();
        return move.source().substance().streamKelvin(h, move.source().pressurePa());
    }

    @Test
    void eitherClosedLegOrUndersizedPacketStopsBothLegs() {
        var a = steam(1, 200, 580);
        var b = steam(0.5, 200, 570);
        var open = ClosedFluidChamber.empty(PureFluid.water(), 1000);
        var blocked = steam(2, 200, 590);
        assertNull(a.conditionFlowPair(open, b, blocked, 40, 600, true, 500, 0, 0));
        assertNull(a.conditionFlowPair(blocked, b, open, 40, 600, true, 500, 0, 0));
        var other = ClosedFluidChamber.empty(PureFluid.water(), 1000);
        assertNull(a.conditionFlowPair(open, b, other, 1, 600, true, 500, 0, 0));
        assertNull(a.conditionFlowPair(open, b, other, 40, 600, true, 0, 0, 0));
        var passive = a.conditionFlowPair(open, b, other, 40, 520, true, 0, 0, 0);
        assertNotNull(passive);
        assertEquals(0, passive.workEu());
        assertEquals(0, passive.usefulHeatEu());
    }
}
