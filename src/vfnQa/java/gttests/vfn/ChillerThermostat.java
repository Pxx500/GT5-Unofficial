package gttests.vfn;

import static net.minecraftforge.common.util.ForgeDirection.NORTH;
import static net.minecraftforge.common.util.ForgeDirection.UP;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.util.Direction;

import com.gtnewhorizons.horizonqa.api.GameTestHelper;

import gregtech.api.GregTechAPI;
import gregtech.api.covers.CoverRegistry;
import gregtech.api.enums.ItemList;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.integratedfluid.MTEIntegratedFluidPipe;
import gregtech.common.covers.CoverIFNDetectorBase;

final class ChillerThermostat {
    private ChillerThermostat() {}

    static void install(GameTestHelper h, RemoteMachineSite site, IGregTechTileEntity controller, double onAboveK) {
        var world = site.world();
        var load = site.tile(3, 2, 1);
        h.assertTrue(load != null && load.getMetaTileEntity() instanceof MTEIntegratedFluidPipe, "Water load pipe at (3,2,1)");
        h.assertTrue(controller == site.tile(0, 0, 0) && controller.getFrontFacing() == NORTH, "North-facing chiller at origin");
        var sensor = ItemList.Cover_IFNTemperatureDetector.get(1);
        var work = ItemList.Cover_Controller.get(1);
        h.assertTrue(!load.hasCoverAtSide(UP) && CoverRegistry.getCoverPlacer(sensor).isCoverPlaceable(UP, sensor, load)
            && load.getMetaTileEntity().allowCoverOnSide(UP, sensor), "Temperature detector fits on top of the water load");
        h.assertTrue(!controller.hasCoverAtSide(UP) && CoverRegistry.getCoverPlacer(work).isCoverPlaceable(UP, work, controller)
            && controller.getMetaTileEntity().allowCoverOnSide(UP, work), "Work cover fits on top of the chiller");
        for (int z : new int[]{-2, 0}) {
            int x = site.x(), y = site.y() + 1, absZ = site.z() + z;
            var casing = world.getBlock(x, y, absZ);
            h.assertTrue(casing == GregTechAPI.sBlockCasings2 && casing.shouldCheckWeakPower(world, x, y, absZ, UP.ordinal()),
                "Conductive steel casing at (0,1," + z + ")");
        }

        // The dust steps down to the hot return pump roof without touching any fluid port
        for (int[] p : new int[][]{{3,3,1}, {3,3,0}, {3,2,-1}, {3,1,-2}, {2,1,-2}, {0,0,-1}})
            place(h, site, p[0], p[1], p[2], Blocks.stone, 0);
        for (int[] p : new int[][]{{3,4,1}, {3,4,0}, {3,3,-1}, {3,2,-2}, {2,2,-2}, {1,2,-2}, {0,2,-2}})
            place(h, site, p[0], p[1], p[2], Blocks.redstone_wire, 0);
        // Diode metadata selects the input direction: read the roof to the north, drive the casing to the south
        place(h, site, 0, 1, -1, Blocks.unpowered_repeater, Direction.facingToDirection[NORTH.ordinal()]);

        load.attachCover(((CoverIFNDetectorBase) CoverRegistry.buildCover(sensor, UP, load))
            .setRange(onAboveK, 1000));
        load.setRedstoneOutputStrength(UP, true);
        controller.attachCover(CoverRegistry.buildCover(work, UP, controller));
    }

    private static void place(GameTestHelper h, RemoteMachineSite site, int dx, int dy, int dz, Block block, int meta) {
        int x = site.x() + dx, y = site.y() + dy, z = site.z() + dz;
        var world = site.world();
        h.assertTrue(world.isAirBlock(x, y, z) && block.canPlaceBlockAt(world, x, y, z)
            && world.setBlock(x, y, z, block, meta, 3), "Thermostat wiring needs clear, supported space at (" + dx + "," + dy + "," + dz + ")");
    }
}
